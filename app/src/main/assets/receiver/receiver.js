(() => {
  'use strict';

  const TYPE_VIDEO = 0x01;
  const TYPE_AUDIO = 0x02;
  const FLAG_KEYFRAME = 0x01;
  const FLAG_CONFIG = 0x02;
  const FLAG_HEVC = 0x04;

  const canvas = document.getElementById('videoCanvas');
  const ctx = canvas.getContext('2d', { alpha: false, desynchronized: true });
  const mseVideo = document.getElementById('mseVideo');
  const overlayBanner = document.getElementById('overlayBanner');
  const overlayStatus = document.getElementById('overlayStatus');
  const overlayDot = document.getElementById('overlayDot');
  const statusDot = document.getElementById('statusDot');
  const codecWarning = document.getElementById('codecWarning');
  const pinPrompt = document.getElementById('pinPrompt');
  const pinInput = document.getElementById('pinInput');
  const pinConnectBtn = document.getElementById('pinConnectBtn');
  const toastEl = document.getElementById('toast');

  const statEngine = document.getElementById('statEngine');
  const statRes = document.getElementById('statRes');
  const statFps = document.getElementById('statFps');
  const statBitrate = document.getElementById('statBitrate');
  const statRtt = document.getElementById('statRtt');
  const statDrops = document.getElementById('statDrops');
  const statCodec = document.getElementById('statCodec');
  const presetSelect = document.getElementById('presetSelect');
  const engineSelect = document.getElementById('engineSelect');

  let ws = null;
  let activeEngine = 'auto'; // 'webcodecs' | 'mse' | 'mp4'
  let forcedEngine = 'auto';
  let decoder = null;
  let decoderCodecString = '';
  let cachedConfigBytes = null;
  let waitingForKeyframe = true;
  let reconnectDelay = 300;
  let reconnectTimer = null;
  let pingTimer = null;
  let sessionPin = new URLSearchParams(location.search).get('pin') || '';
  let lastRtt = 0;

  // MSE state
  let mediaSource = null;
  let sourceBuffer = null;
  let mseQueue = [];
  let mseCodecStr = 'avc1.64002a';
  let mseFrameCountPrev = 0;

  let renderedFramesWindow = 0;
  let receivedBytesWindow = 0;
  let droppedFramesTotal = 0;
  let statsWindowStart = performance.now();
  let lastServerDrops = 0;

  // Audio playback state
  let audioEnabled = false;
  let audioCtx = null;
  let nextAudioTime = 0;

  // Pointer state
  let pointerDown = false;
  let downPos = { x: 0, y: 0 };
  let downTime = 0;
  let lastWheelSent = 0;

  function showToast(msg) {
    toastEl.textContent = msg;
    toastEl.classList.remove('hidden');
    clearTimeout(showToast._t);
    showToast._t = setTimeout(() => toastEl.classList.add('hidden'), 2600);
  }

  function activeSurface() {
    return activeEngine === 'webcodecs' ? canvas : mseVideo;
  }

  function chooseEngine() {
    if (forcedEngine === 'webcodecs' && 'VideoDecoder' in window) return 'webcodecs';
    if (forcedEngine === 'mse' && 'MediaSource' in window) return 'mse';
    // Auto: WebCodecs for ultra-low-latency secure context (USB 127.0.0.1 / HTTPS),
    // Universal MSE fMP4 for plain HTTP LAN across ALL laptops, Macs, Smart TVs & projectors!
    if ('VideoDecoder' in window && window.isSecureContext) return 'webcodecs';
    if ('MediaSource' in window) return 'mse';
    return 'mp4';
  }

  function setConnState(state, message) {
    overlayStatus.textContent = message;
    statusDot.classList.remove('live', 'error');
    overlayDot.classList.remove('live', 'error');
    if (state === 'live') {
      statusDot.classList.add('live');
      overlayDot.classList.add('live');
      overlayBanner.classList.remove('visible');
      pinPrompt.classList.add('hidden');
      codecWarning.classList.add('hidden');
    } else if (state === 'error') {
      statusDot.classList.add('error');
      overlayDot.classList.add('error');
      overlayBanner.classList.add('visible');
    } else {
      overlayBanner.classList.add('visible');
    }
  }

  function extractH264CodecString(annexB) {
    if (!annexB) return 'avc1.64002a';
    for (let i = 0; i < annexB.length - 6; i++) {
      let scLen = 0;
      if (annexB[i] === 0 && annexB[i + 1] === 0 && annexB[i + 2] === 1) scLen = 3;
      else if (annexB[i] === 0 && annexB[i + 1] === 0 && annexB[i + 2] === 0 && annexB[i + 3] === 1) scLen = 4;
      if (scLen > 0) {
        const nalPos = i + scLen;
        if ((annexB[nalPos] & 0x1F) === 7 && nalPos + 3 < annexB.length) {
          const p = annexB[nalPos + 1].toString(16).padStart(2, '0');
          const c = annexB[nalPos + 2].toString(16).padStart(2, '0');
          const l = annexB[nalPos + 3].toString(16).padStart(2, '0');
          return `avc1.${p}${c}${l}`;
        }
        i = nalPos;
      }
    }
    return 'avc1.64002a';
  }

  function destroyWebCodecs() {
    if (decoder) {
      try { if (decoder.state !== 'closed') decoder.close(); } catch (_) {}
      decoder = null;
      decoderCodecString = '';
    }
    waitingForKeyframe = true;
  }

  function destroyMse() {
    mseQueue = [];
    sourceBuffer = null;
    if (mediaSource) {
      try { if (mediaSource.readyState === 'open') mediaSource.endOfStream(); } catch (_) {}
      mediaSource = null;
    }
    try { mseVideo.removeAttribute('src'); mseVideo.load(); } catch (_) {}
  }

  let mseHasInit = false;
  let lastMseInit = null;

  function isFtypBox(u8) {
    return u8 && u8.byteLength >= 8 &&
      u8[4] === 0x66 && u8[5] === 0x74 && u8[6] === 0x79 && u8[7] === 0x70;
  }

  function initMseStream(codecString) {
    destroyMse();
    mseHasInit = false;
    mseCodecStr = codecString || 'avc1.64002a';
    const mime = `video/mp4; codecs="${mseCodecStr}"`;
    if (!('MediaSource' in window) || !MediaSource.isTypeSupported(mime)) {
      codecWarning.classList.remove('hidden');
      codecWarning.innerHTML =
        `Browser does not support <code>${mime}</code> via MSE. Switch phone codec to <strong>H.264</strong> or open <code>/live.mp4</code> in VLC.`;
      return false;
    }
    statCodec.textContent = 'H.264';
    mediaSource = new MediaSource();
    mseVideo.src = URL.createObjectURL(mediaSource);
    mediaSource.addEventListener('sourceopen', () => {
      try {
        sourceBuffer = mediaSource.addSourceBuffer(mime);
        sourceBuffer.mode = 'sequence';
        sourceBuffer.addEventListener('updateend', () => {
          // Chase live edge aggressively so latency never drifts upward
          if (mseVideo.buffered.length) {
            const end = mseVideo.buffered.end(mseVideo.buffered.length - 1);
            if (end - mseVideo.currentTime > 0.30) {
              mseVideo.currentTime = Math.max(0, end - 0.10);
            }
            if (end > 8.0 && !sourceBuffer.updating) {
              try { sourceBuffer.remove(0, end - 3.0); } catch (_) {}
            }
          }
          flushMseQueue();
        });
        sourceBuffer.addEventListener('error', () => {
          mseHasInit = false;
          sendControl({ type: 'request_init' });
        });
        mseVideo.play().catch(() => {});
        if (lastMseInit && !mseHasInit) {
          mseQueue.unshift(lastMseInit);
        }
        flushMseQueue();
      } catch (e) {
        console.error('MSE SourceBuffer error:', e);
        setConnState('error', 'MSE buffer failed — switch to H.264 on your phone');
      }
    });
    return true;
  }

  function flushMseQueue() {
    if (!sourceBuffer || sourceBuffer.updating || mseQueue.length === 0) return;
    const chunk = mseQueue.shift();
    if (isFtypBox(chunk)) {
      lastMseInit = chunk;
      mseHasInit = true;
    } else if (!mseHasInit) {
      // Never feed moof+mdat before ftyp+moov init segment!
      if (lastMseInit) {
        mseQueue.unshift(chunk);
        mseQueue.unshift(lastMseInit);
      } else {
        sendControl({ type: 'request_init' });
      }
      return;
    }
    try {
      sourceBuffer.appendBuffer(chunk);
      if (mseHasInit && mseVideo.paused) mseVideo.play().catch(() => {});
    } catch (e) {
      if (e.name === 'QuotaExceededError') {
        try {
          if (mseVideo.buffered.length) {
            const end = mseVideo.buffered.end(mseVideo.buffered.length - 1);
            if (end > 2) sourceBuffer.remove(0, end - 1.5);
          }
          mseQueue.unshift(chunk);
        } catch (_) {}
      } else {
        droppedFramesTotal++;
        mseQueue = [];
        mseHasInit = false;
        sendControl({ type: 'request_init' });
      }
    }
  }

  mseVideo.addEventListener('loadedmetadata', () => {
    if (mseVideo.videoWidth && mseVideo.videoHeight) {
      statRes.textContent = `${mseVideo.videoWidth}×${mseVideo.videoHeight}`;
    }
    mseVideo.play().catch(() => {});
  });
  mseVideo.addEventListener('playing', () => {
    clearInterval(window._dexKeyRetry);
    setConnState('live', 'Streaming Universal 1080p60 (MSE)');
  });

  function configureWebCodecs(isHevc, configPayload) {
    const codecStr = isHevc ? 'hev1.1.6.L120.90' : extractH264CodecString(configPayload);
    if (decoder && decoder.state === 'configured' && decoderCodecString === codecStr) return;
    destroyWebCodecs();
    decoderCodecString = codecStr;
    statCodec.textContent = isHevc ? 'HEVC' : 'H.264';
    try {
      decoder = new VideoDecoder({
        output: (frame) => {
          if (canvas.width !== frame.displayWidth || canvas.height !== frame.displayHeight) {
            canvas.width = frame.displayWidth;
            canvas.height = frame.displayHeight;
            statRes.textContent = `${frame.displayWidth}×${frame.displayHeight}`;
          }
          ctx.drawImage(frame, 0, 0);
          frame.close();
          renderedFramesWindow++;
          setConnState('live', 'Streaming WebCodecs 1080p60');
        },
        error: () => {
          droppedFramesTotal++;
          waitingForKeyframe = true;
          sendControl({ type: 'request_keyframe' });
        }
      });
      decoder.configure({ codec: codecStr, optimizeForLatency: true, hardwareAcceleration: 'prefer-hardware' });
      waitingForKeyframe = true;
    } catch (_) {
      setConnState('error', 'WebCodecs unsupported — switching to Universal MSE…');
      forcedEngine = 'mse';
      engineSelect.value = 'mse';
      connect();
    }
  }

  function handleWebCodecsPacket(buf) {
    if (buf.byteLength < 10) return;
    const view = new DataView(buf);
    const flags = view.getUint8(1);
    const isKeyframe = (flags & FLAG_KEYFRAME) !== 0;
    const isConfig = (flags & FLAG_CONFIG) !== 0;
    const isHevc = (flags & FLAG_HEVC) !== 0;
    const ptsUs = view.getUint32(2, false) * 4294967296 + view.getUint32(6, false);
    const payload = new Uint8Array(buf, 10);
    receivedBytesWindow += payload.byteLength;

    if (isConfig) {
      cachedConfigBytes = payload.slice();
      configureWebCodecs(isHevc, cachedConfigBytes);
      return;
    }
    if (!decoder || decoder.state !== 'configured') {
      configureWebCodecs(isHevc, isKeyframe ? payload : cachedConfigBytes);
    }
    if (!decoder || decoder.state !== 'configured') return;
    if (waitingForKeyframe && !isKeyframe) return;
    if (isKeyframe) waitingForKeyframe = false;
    if (decoder.decodeQueueSize > 4 && !isKeyframe) {
      droppedFramesTotal++;
      waitingForKeyframe = true;
      sendControl({ type: 'request_keyframe' });
      return;
    }
    try {
      decoder.decode(new EncodedVideoChunk({ type: isKeyframe ? 'key' : 'delta', timestamp: ptsUs, data: payload }));
    } catch (_) {
      droppedFramesTotal++;
      waitingForKeyframe = true;
      sendControl({ type: 'request_keyframe' });
    }
  }

  function handleAudioPacket(buf) {
    if (!audioEnabled || !audioCtx || buf.byteLength < 6) return;
    const view = new DataView(buf);
    const channels = view.getUint8(1) || 2;
    const sampleRate = view.getUint32(2, false) || 48000;
    const samplesPerChannel = Math.floor((buf.byteLength - 6) / (2 * channels));
    if (samplesPerChannel <= 0) return;
    const pcmView = new DataView(buf, 6);
    const audioBuf = audioCtx.createBuffer(channels, samplesPerChannel, sampleRate);
    for (let ch = 0; ch < channels; ch++) {
      const out = audioBuf.getChannelData(ch);
      for (let i = 0; i < samplesPerChannel; i++) {
        out[i] = pcmView.getInt16((i * channels + ch) * 2, true) / 32768.0;
      }
    }
    const src = audioCtx.createBufferSource();
    src.buffer = audioBuf;
    src.connect(audioCtx.destination);
    const now = audioCtx.currentTime;
    if (nextAudioTime < now || nextAudioTime > now + 0.18) nextAudioTime = now + 0.03;
    src.start(nextAudioTime);
    nextAudioTime += audioBuf.duration;
  }

  function sendControl(obj) {
    if (ws && ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(obj));
  }

  function connect() {
    clearTimeout(reconnectTimer);
    clearInterval(pingTimer);
    if (ws) { try { ws.close(); } catch (_) {} ws = null; }
    destroyWebCodecs();
    destroyMse();

    activeEngine = chooseEngine();
    if (activeEngine === 'webcodecs') {
      canvas.classList.remove('hidden');
      mseVideo.classList.add('hidden');
      statEngine.textContent = 'WebCodecs';
    } else {
      canvas.classList.add('hidden');
      mseVideo.classList.remove('hidden');
      statEngine.textContent = activeEngine === 'mse' ? 'MSE fMP4' : 'MP4';
    }

    if (activeEngine === 'mp4') {
      const q = sessionPin ? `?pin=${encodeURIComponent(sessionPin)}` : '';
      mseVideo.src = `/live.mp4${q}`;
      mseVideo.play().catch(() => {});
      setConnState('live', 'Direct HTTP MP4 Stream');
      return;
    }

    const proto = location.protocol === 'https:' ? 'wss' : 'ws';
    const params = new URLSearchParams();
    if (activeEngine === 'mse') params.set('mode', 'mse');
    if (sessionPin) params.set('pin', sessionPin);
    const qs = params.toString() ? `?${params.toString()}` : '';
    const wsUrl = `${proto}://${location.host}/ws${qs}`;
    setConnState('connecting', `Connecting (${statEngine.textContent}) to ${location.host}…`);

    try {
      ws = new WebSocket(wsUrl);
      ws.binaryType = 'arraybuffer';
    } catch (_) {
      scheduleReconnect('Socket error — retrying…');
      return;
    }

    ws.onopen = () => {
      reconnectDelay = 300;
      waitingForKeyframe = true;
      setConnState('connecting', `Connected (${statEngine.textContent}) — waiting for 1080p60 keyframe…`);
      sendControl({ type: 'request_init' });
      let waitTicks = 0;
      clearInterval(window._dexKeyRetry);
      window._dexKeyRetry = setInterval(() => {
        if (!overlayBanner.classList.contains('visible')) {
          clearInterval(window._dexKeyRetry);
          return;
        }
        waitTicks++;
        if (ws && ws.readyState === WebSocket.OPEN) {
          sendControl({ type: waitTicks % 2 === 0 ? 'request_init' : 'request_keyframe' });
        }
      }, 1200);
      pingTimer = setInterval(() => {
        sendControl({ type: 'ping', ts: performance.now(), rtt: Math.round(lastRtt) });
      }, 1500);
    };

    ws.onmessage = (ev) => {
      if (ev.data instanceof ArrayBuffer) {
        if (activeEngine === 'mse') {
          receivedBytesWindow += ev.data.byteLength;
          if (mseQueue.length > 28) {
            droppedFramesTotal++;
            mseQueue = [];
            sendControl({ type: 'request_keyframe' });
          } else {
            mseQueue.push(new Uint8Array(ev.data));
            flushMseQueue();
          }
          return;
        }
        const type = new Uint8Array(ev.data, 0, 1)[0];
        if (type === TYPE_VIDEO) handleWebCodecsPacket(ev.data);
        else if (type === TYPE_AUDIO) handleAudioPacket(ev.data);
      } else if (typeof ev.data === 'string') {
        try {
          const msg = JSON.parse(ev.data);
          if (msg.type === 'pong') {
            lastRtt = Math.max(0, performance.now() - msg.ts);
            statRtt.textContent = `${Math.round(lastRtt)} ms`;
          } else if (msg.type === 'hello') {
            if (msg.preset) presetSelect.value = msg.preset;
            if (msg.streamMode) window._dexStreamMode = msg.streamMode;
            if (msg.width && msg.height) statRes.textContent = `${msg.width}×${msg.height}`;
            if (msg.codec) statCodec.textContent = msg.codec;
            if (typeof msg.droppedFrames === 'number') lastServerDrops = msg.droppedFrames;
            if (activeEngine === 'mse') {
              initMseStream(msg.mseCodec || 'avc1.64002a');
            }
          } else if (msg.type === 'clipboard') {
            const clipText = document.getElementById('clipText');
            clipText.value = msg.text || '';
            if (navigator.clipboard && msg.text) navigator.clipboard.writeText(msg.text).catch(() => {});
            showToast('Clipboard synced from phone');
          } else if (msg.type === 'server_error') {
            setConnState('error', msg.message || 'Phone reported an encoder/display error');
          } else if (msg.type === 'telemetry') {
            if (msg.streamMode) window._dexStreamMode = msg.streamMode;
            if (typeof msg.droppedFrames === 'number') lastServerDrops = msg.droppedFrames;
            if (overlayBanner.classList.contains('visible') && typeof msg.framesSent === 'number') {
              overlayStatus.textContent =
                `Connected (${statEngine.textContent}) — waiting for keyframe… (enc: ${msg.encoderName || '?'}, frames: ${msg.framesSent}, keys: ${msg.keyframesSent || 0})`;
            }
          }
        } catch (_) {}
      }
    };

    ws.onclose = (ev) => {
      clearInterval(pingTimer);
      destroyWebCodecs();
      destroyMse();
      if (ev.code === 1006 && !sessionPin) {
        fetch('/api/info')
          .then((r) => r.json())
          .then((info) => {
            if (info && info.requirePin) {
              pinPrompt.classList.remove('hidden');
              setConnState('error', 'Enter the 6-digit PIN shown on your phone');
            } else {
              scheduleReconnect('Stream paused — reconnecting automatically…');
            }
          })
          .catch(() => scheduleReconnect('Phone unreachable — auto-reconnecting…'));
      } else {
        scheduleReconnect('Connection interrupted — auto-reconnecting…');
      }
    };
  }

  function scheduleReconnect(reason) {
    setConnState('error', reason);
    clearTimeout(reconnectTimer);
    reconnectTimer = setTimeout(connect, reconnectDelay);
    reconnectDelay = Math.min(reconnectDelay * 1.6, 2500);
  }

  function getNormalizedPointer(e) {
    const el = activeSurface();
    const rect = el.getBoundingClientRect();
    const srcW = el === canvas ? canvas.width : mseVideo.videoWidth;
    const srcH = el === canvas ? canvas.height : mseVideo.videoHeight;
    if (!srcW || !srcH || !rect.width || !rect.height) return null;
    if (el.classList.contains('fill')) {
      return {
        x: Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width)),
        y: Math.max(0, Math.min(1, (e.clientY - rect.top) / rect.height))
      };
    }
    const vidAspect = srcW / srcH;
    const boxAspect = rect.width / rect.height;
    let drawW = rect.width, drawH = rect.height, offX = 0, offY = 0;
    if (boxAspect > vidAspect) {
      drawW = rect.height * vidAspect;
      offX = (rect.width - drawW) / 2;
    } else {
      drawH = rect.width / vidAspect;
      offY = (rect.height - drawH) / 2;
    }
    return {
      x: Math.max(0, Math.min(1, (e.clientX - rect.left - offX) / drawW)),
      y: Math.max(0, Math.min(1, (e.clientY - rect.top - offY) / drawH))
    };
  }

  let lastMoveSent = 0;

  function isDesktopMode() {
    return (window._dexStreamMode || 'DESKTOP') === 'DESKTOP';
  }

  function bindInputHandlers(el) {
    el.addEventListener('contextmenu', (e) => e.preventDefault());
    el.addEventListener('pointermove', (e) => {
      if (!isDesktopMode()) return;
      const now = performance.now();
      if (now - lastMoveSent < 22) return; // ~45 Hz smooth cursor
      lastMoveSent = now;
      const pt = getNormalizedPointer(e);
      if (pt) sendControl({ type: 'move', x: pt.x, y: pt.y });
    });
    el.addEventListener('pointerdown', (e) => {
      el.focus();
      const pt = getNormalizedPointer(e);
      if (isDesktopMode()) {
        if (!pt) return;
        pointerDown = true;
        sendControl({ type: 'mousedown', x: pt.x, y: pt.y, button: e.button });
        return;
      }
      if (e.button === 2) { sendControl({ type: 'action', action: 'back' }); return; }
      if (e.button === 1) { e.preventDefault(); sendControl({ type: 'action', action: 'home' }); return; }
      if (!pt) return;
      pointerDown = true;
      downPos = pt;
      downTime = performance.now();
    });
    el.addEventListener('pointerup', (e) => {
      if (!pointerDown) return;
      pointerDown = false;
      const pt = getNormalizedPointer(e);
      if (!pt) return;
      if (isDesktopMode()) {
        sendControl({ type: 'mouseup', x: pt.x, y: pt.y });
        return;
      }
      const dist = Math.hypot(pt.x - downPos.x, pt.y - downPos.y);
      const dur = Math.max(20, Math.min(900, Math.round(performance.now() - downTime)));
      if (dist < 0.015) sendControl({ type: 'tap', x: pt.x, y: pt.y, durationMs: dur > 380 ? dur : 45 });
      else sendControl({ type: 'swipe', x1: downPos.x, y1: downPos.y, x2: pt.x, y2: pt.y, durationMs: Math.max(90, dur) });
    });
    el.addEventListener('wheel', (e) => {
      e.preventDefault();
      const now = performance.now();
      if (now - lastWheelSent < 70) return;
      lastWheelSent = now;
      const pt = getNormalizedPointer(e) || { x: 0.5, y: 0.5 };
      const dy = e.deltaY > 0 ? -0.18 : 0.18;
      if (isDesktopMode()) {
        sendControl({ type: 'scroll', x: pt.x, y: pt.y, dy });
        return;
      }
      const startY = Math.max(0.15, Math.min(0.85, pt.y));
      sendControl({ type: 'swipe', x1: pt.x, y1: startY, x2: pt.x, y2: Math.max(0.05, Math.min(0.95, startY + dy)), durationMs: 140 });
    }, { passive: false });
    el.addEventListener('keydown', (e) => {
      if (e.target.tagName === 'INPUT' || e.target.tagName === 'TEXTAREA') return;
      if (e.key === 'Escape') { sendControl({ type: 'action', action: 'back' }); return; }
      if (e.key === 'Enter') { e.preventDefault(); sendControl({ type: 'key', key: 'ENTER' }); return; }
      if (e.key === 'Backspace') { e.preventDefault(); sendControl({ type: 'key', key: 'BACKSPACE' }); return; }
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'v') {
        navigator.clipboard.readText().then((txt) => { if (txt) sendControl({ type: 'text', text: txt }); }).catch(() => {});
        return;
      }
      if (e.key.length === 1 && !e.ctrlKey && !e.metaKey && !e.altKey) {
        e.preventDefault();
        sendControl({ type: 'text', text: e.key });
      }
    });
  }

  bindInputHandlers(canvas);
  bindInputHandlers(mseVideo);

  engineSelect.addEventListener('change', () => {
    forcedEngine = engineSelect.value;
    showToast(`Switching engine to ${engineSelect.options[engineSelect.selectedIndex].text}`);
    connect();
  });

  presetSelect.addEventListener('change', () => {
    sendControl({ type: 'preset', preset: presetSelect.value });
    showToast(`Switched quality to ${presetSelect.options[presetSelect.selectedIndex].text}`);
  });

  document.getElementById('btnAudio').addEventListener('click', (e) => {
    audioEnabled = !audioEnabled;
    if (audioEnabled && !audioCtx) audioCtx = new (window.AudioContext || window.webkitAudioContext)({ sampleRate: 48000 });
    if (audioCtx && audioEnabled && audioCtx.state === 'suspended') audioCtx.resume();
    e.currentTarget.textContent = audioEnabled ? '🔊' : '🔇';
    e.currentTarget.classList.toggle('active', audioEnabled);
    showToast(audioEnabled ? (activeEngine === 'mse' ? 'Audio plays best in WebCodecs/USB mode' : 'Phone audio enabled') : 'Phone audio muted');
  });

  document.getElementById('btnKeyframe').addEventListener('click', () => {
    waitingForKeyframe = true;
    mseHasInit = false;
    sendControl({ type: 'request_init' });
    showToast('Requested fresh 1080p keyframe');
  });

  document.getElementById('btnScale').addEventListener('click', () => {
    canvas.classList.toggle('fill');
    mseVideo.classList.toggle('fill');
  });

  document.getElementById('btnTvMode').addEventListener('click', () => {
    const q = sessionPin ? `?pin=${encodeURIComponent(sessionPin)}` : '';
    location.href = `/tv${q}`;
  });

  document.getElementById('btnFullscreen').addEventListener('click', () => {
    if (!document.fullscreenElement) document.documentElement.requestFullscreen().catch(() => {});
    else document.exitFullscreen().catch(() => {});
  });

  document.getElementById('btnShot').addEventListener('click', () => {
    let dataUrl = '';
    if (activeEngine === 'webcodecs' && canvas.width) {
      dataUrl = canvas.toDataURL('image/png');
    } else if (mseVideo.videoWidth) {
      const tmp = document.createElement('canvas');
      tmp.width = mseVideo.videoWidth;
      tmp.height = mseVideo.videoHeight;
      tmp.getContext('2d').drawImage(mseVideo, 0, 0);
      dataUrl = tmp.toDataURL('image/png');
    }
    if (!dataUrl) return;
    const link = document.createElement('a');
    link.download = `DexPro-1080p-${Date.now()}.png`;
    link.href = dataUrl;
    link.click();
    showToast('Saved full-res screenshot');
  });

  document.getElementById('btnBack').addEventListener('click', () => sendControl({ type: 'action', action: 'back' }));
  document.getElementById('btnHome').addEventListener('click', () => sendControl({ type: 'action', action: 'home' }));
  document.getElementById('btnRecents').addEventListener('click', () => sendControl({ type: 'action', action: 'recents' }));
  document.getElementById('btnNotif').addEventListener('click', () => sendControl({ type: 'action', action: 'notifications' }));

  pinConnectBtn.addEventListener('click', () => {
    sessionPin = pinInput.value.trim();
    if (sessionPin.length === 6) connect();
  });

  // App launcher drawer
  const appsDrawer = document.getElementById('appsDrawer');
  const appsGrid = document.getElementById('appsGrid');
  const appSearch = document.getElementById('appSearch');
  let allApps = [];
  function renderApps(filter = '') {
    const q = filter.toLowerCase();
    appsGrid.innerHTML = '';
    allApps
      .filter((a) => !q || a.label.toLowerCase().includes(q) || a.category.toLowerCase().includes(q))
      .forEach((app) => {
        const btn = document.createElement('button');
        btn.className = 'app-item';
        btn.innerHTML = `<strong>${app.label}</strong><small>${app.category}</small>`;
        btn.onclick = () => {
          sendControl({ type: 'launch_app', package: app.packageName, adjacent: true });
          appsDrawer.classList.add('hidden');
          showToast(`Launching ${app.label}`);
        };
        appsGrid.appendChild(btn);
      });
  }
  document.getElementById('btnApps').addEventListener('click', () => {
    appsDrawer.classList.toggle('hidden');
    if (!appsDrawer.classList.contains('hidden')) {
      fetch('/api/apps')
        .then((r) => r.json())
        .then((data) => { allApps = data.apps || []; renderApps(appSearch.value); })
        .catch(() => showToast('Failed to load phone apps'));
    }
  });
  document.getElementById('closeApps').addEventListener('click', () => appsDrawer.classList.add('hidden'));
  appSearch.addEventListener('input', () => renderApps(appSearch.value));

  // Clipboard drawer
  const clipPanel = document.getElementById('clipPanel');
  const clipText = document.getElementById('clipText');
  document.getElementById('btnClipboard').addEventListener('click', () => clipPanel.classList.toggle('hidden'));
  document.getElementById('closeClip').addEventListener('click', () => clipPanel.classList.add('hidden'));
  document.getElementById('btnClipPush').addEventListener('click', () => {
    sendControl({ type: 'clipboard_push', text: clipText.value });
    showToast('Clipboard sent to phone');
  });
  document.getElementById('btnClipPull').addEventListener('click', () => sendControl({ type: 'clipboard_pull' }));

  // File upload
  const fileInput = document.getElementById('fileInput');
  const dropOverlay = document.getElementById('dropOverlay');
  document.getElementById('btnUpload').addEventListener('click', () => fileInput.click());
  fileInput.addEventListener('change', () => uploadFiles(fileInput.files));
  async function uploadFiles(files) {
    for (const file of files) {
      showToast(`Sending ${file.name}…`);
      try {
        const res = await fetch(`/api/upload?name=${encodeURIComponent(file.name)}`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/octet-stream', 'X-File-Name': file.name },
          body: file
        });
        const data = await res.json();
        showToast(data.ok ? `Sent ${data.name} → Downloads/DexPro` : `Upload failed: ${data.error}`);
      } catch (_) {
        showToast(`Upload error: ${file.name}`);
      }
    }
    fileInput.value = '';
  }
  window.addEventListener('dragover', (e) => { e.preventDefault(); dropOverlay.classList.remove('hidden'); });
  window.addEventListener('dragleave', (e) => { if (e.relatedTarget === null) dropOverlay.classList.add('hidden'); });
  window.addEventListener('drop', (e) => {
    e.preventDefault();
    dropOverlay.classList.add('hidden');
    if (e.dataTransfer.files.length) uploadFiles(e.dataTransfer.files);
  });

  // Fullscreen idle fade
  let idleTimer = null;
  window.addEventListener('mousemove', () => {
    document.body.classList.remove('fullscreen-idle');
    clearTimeout(idleTimer);
    if (document.fullscreenElement) idleTimer = setTimeout(() => document.body.classList.add('fullscreen-idle'), 2600);
  });

  // Live telemetry HUD every 1s
  setInterval(() => {
    const now = performance.now();
    const elapsedSec = Math.max(0.25, (now - statsWindowStart) / 1000);
    let fps = 0;
    if (activeEngine === 'webcodecs') {
      fps = Math.round(renderedFramesWindow / elapsedSec);
    } else if (mseVideo.getVideoPlaybackQuality) {
      const q = mseVideo.getVideoPlaybackQuality();
      fps = Math.round((q.totalVideoFrames - mseFrameCountPrev) / elapsedSec);
      mseFrameCountPrev = q.totalVideoFrames;
    }
    const mbps = (receivedBytesWindow * 8) / (elapsedSec * 1_000_000);
    statFps.textContent = `${Math.max(0, fps)} fps`;
    statBitrate.textContent = `${mbps.toFixed(1)} Mbps`;
    statDrops.textContent = `drop ${droppedFramesTotal + lastServerDrops}`;
    renderedFramesWindow = 0;
    receivedBytesWindow = 0;
    statsWindowStart = now;
  }, 1000);

  connect();
})();
