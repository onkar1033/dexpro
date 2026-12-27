(() => {
  'use strict';

  const TYPE_VIDEO = 0x01;
  const TYPE_AUDIO = 0x02;
  const FLAG_KEYFRAME = 0x01;
  const FLAG_CONFIG = 0x02;
  const FLAG_HEVC = 0x04;

  const canvas = document.getElementById('videoCanvas');
  const ctx = canvas.getContext('2d', { alpha: false, desynchronized: true });
  const overlayBanner = document.getElementById('overlayBanner');
  const overlayStatus = document.getElementById('overlayStatus');
  const overlayDot = document.getElementById('overlayDot');
  const statusDot = document.getElementById('statusDot');
  const codecWarning = document.getElementById('codecWarning');
  const pinPrompt = document.getElementById('pinPrompt');
  const pinInput = document.getElementById('pinInput');
  const pinConnectBtn = document.getElementById('pinConnectBtn');
  const toastEl = document.getElementById('toast');

  const statRes = document.getElementById('statRes');
  const statFps = document.getElementById('statFps');
  const statBitrate = document.getElementById('statBitrate');
  const statRtt = document.getElementById('statRtt');
  const statDrops = document.getElementById('statDrops');
  const statCodec = document.getElementById('statCodec');
  const presetSelect = document.getElementById('presetSelect');

  let ws = null;
  let decoder = null;
  let decoderCodecString = '';
  let cachedConfigBytes = null;
  let isHevcStream = false;
  let waitingForKeyframe = true;
  let reconnectDelay = 300;
  let reconnectTimer = null;
  let pingTimer = null;
  let sessionPin = new URLSearchParams(location.search).get('pin') || '';
  let lastRtt = 0;

  let renderedFramesWindow = 0;
  let receivedBytesWindow = 0;
  let droppedFramesTotal = 0;
  let statsWindowStart = performance.now();
  let lastServerDrops = 0;

  // Audio playback state
  let audioEnabled = false;
  let audioCtx = null;
  let nextAudioTime = 0;

  // Pointer drag state
  let pointerDown = false;
  let downPos = { x: 0, y: 0 };
  let downTime = 0;
  let lastWheelSent = 0;

  function showToast(msg) {
    toastEl.textContent = msg;
    toastEl.classList.remove('hidden');
    clearTimeout(showToast._t);
    showToast._t = setTimeout(() => toastEl.classList.add('hidden'), 2400);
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
    } else if (state === 'error') {
      statusDot.classList.add('error');
      overlayDot.classList.add('error');
      overlayBanner.classList.add('visible');
    } else {
      overlayBanner.classList.add('visible');
    }
  }

  function checkWebCodecsSupport() {
    if (!('VideoDecoder' in window)) {
      codecWarning.classList.remove('hidden');
      codecWarning.innerHTML =
        'WebCodecs hardware decoding requires a <strong>secure context</strong> (Chrome/Edge on <code>http://127.0.0.1:8080</code> via USB <code>adb forward</code>, or HTTPS). ' +
        'On Wi-Fi LAN, open <code>chrome://flags/#unsafely-treat-insecure-origin-as-secure</code> and add <code>' +
        location.origin + '</code>.';
      return false;
    }
    codecWarning.classList.add('hidden');
    return true;
  }

  function extractH264CodecString(annexB) {
    // Parse SPS NAL (type 7) profile_idc, constraint_flags, level_idc → avc1.PPCCLL
    for (let i = 0; i < annexB.length - 6; i++) {
      let scLen = 0;
      if (annexB[i] === 0 && annexB[i + 1] === 0 && annexB[i + 2] === 1) scLen = 3;
      else if (annexB[i] === 0 && annexB[i + 1] === 0 && annexB[i + 2] === 0 && annexB[i + 3] === 1) scLen = 4;
      if (scLen > 0) {
        const nalPos = i + scLen;
        const nalType = annexB[nalPos] & 0x1F;
        if (nalType === 7 && nalPos + 3 < annexB.length) {
          const p = annexB[nalPos + 1].toString(16).padStart(2, '0');
          const c = annexB[nalPos + 2].toString(16).padStart(2, '0');
          const l = annexB[nalPos + 3].toString(16).padStart(2, '0');
          return `avc1.${p}${c}${l}`;
        }
        i = nalPos;
      }
    }
    return 'avc1.64002a'; // High Profile Level 4.2 (1080p60)
  }

  function configureDecoder(isHevc, configPayload) {
    if (!('VideoDecoder' in window)) return;
    const codecStr = isHevc ? 'hev1.1.6.L120.90' : extractH264CodecString(configPayload || new Uint8Array(0));
    if (decoder && decoder.state === 'configured' && decoderCodecString === codecStr) return;

    destroyDecoder();
    decoderCodecString = codecStr;
    isHevcStream = isHevc;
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
          setConnState('live', 'Streaming 1080p60');
        },
        error: (err) => {
          console.warn('WebCodecs decoder error:', err);
          droppedFramesTotal++;
          waitingForKeyframe = true;
          sendControl({ type: 'request_keyframe' });
        }
      });

      const cfg = {
        codec: codecStr,
        optimizeForLatency: true,
        hardwareAcceleration: 'prefer-hardware'
      };
      decoder.configure(cfg);
      waitingForKeyframe = true;
    } catch (e) {
      console.error('Failed to configure VideoDecoder:', codecStr, e);
      // Fallback codec string for strict browsers
      if (!isHevc && codecStr !== 'avc1.42e02a') {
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
              setConnState('live', 'Streaming 1080p60');
            },
            error: () => {
              waitingForKeyframe = true;
              sendControl({ type: 'request_keyframe' });
            }
          });
          decoder.configure({ codec: 'avc1.42e02a', optimizeForLatency: true });
          decoderCodecString = 'avc1.42e02a';
          waitingForKeyframe = true;
        } catch (err2) {
          setConnState('error', 'Hardware decoder unsupported for this codec. Switch to H.264 in DexPro.');
        }
      }
    }
  }

  function destroyDecoder() {
    if (decoder) {
      try {
        if (decoder.state !== 'closed') decoder.close();
      } catch (_) {}
      decoder = null;
      decoderCodecString = '';
    }
    waitingForKeyframe = true;
  }

  function handleVideoPacket(buf) {
    if (buf.byteLength < 10) return;
    const view = new DataView(buf);
    const flags = view.getUint8(1);
    const isKeyframe = (flags & FLAG_KEYFRAME) !== 0;
    const isConfig = (flags & FLAG_CONFIG) !== 0;
    const isHevc = (flags & FLAG_HEVC) !== 0;
    // Read 64-bit big-endian ptsUs safely via two 32-bit halves
    const ptsHi = view.getUint32(2, false);
    const ptsLo = view.getUint32(6, false);
    const ptsUs = ptsHi * 4294967296 + ptsLo;
    const payload = new Uint8Array(buf, 10);

    receivedBytesWindow += payload.byteLength;

    if (isConfig) {
      cachedConfigBytes = payload.slice();
      configureDecoder(isHevc, cachedConfigBytes);
      return;
    }

    if (!decoder || decoder.state !== 'configured') {
      configureDecoder(isHevc, isKeyframe ? payload : cachedConfigBytes);
    }
    if (!decoder || decoder.state !== 'configured') return;

    if (waitingForKeyframe && !isKeyframe) {
      return;
    }
    if (isKeyframe) {
      waitingForKeyframe = false;
    }

    // If browser decode queue builds up beyond 4 frames, skip non-keyframes to preserve live latency
    if (decoder.decodeQueueSize > 4 && !isKeyframe) {
      droppedFramesTotal++;
      waitingForKeyframe = true;
      sendControl({ type: 'request_keyframe' });
      return;
    }

    try {
      const chunk = new EncodedVideoChunk({
        type: isKeyframe ? 'key' : 'delta',
        timestamp: ptsUs,
        data: payload
      });
      decoder.decode(chunk);
    } catch (e) {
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
    const pcmBytes = buf.byteLength - 6;
    const samplesPerChannel = Math.floor(pcmBytes / (2 * channels));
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
    if (nextAudioTime < now || nextAudioTime > now + 0.18) {
      nextAudioTime = now + 0.03;
    }
    src.start(nextAudioTime);
    nextAudioTime += audioBuf.duration;
  }

  function sendControl(obj) {
    if (ws && ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify(obj));
    }
  }

  function connect() {
    clearTimeout(reconnectTimer);
    if (!checkWebCodecsSupport()) return;

    const proto = location.protocol === 'https:' ? 'wss' : 'ws';
    const qs = sessionPin ? `?pin=${encodeURIComponent(sessionPin)}` : '';
    const wsUrl = `${proto}://${location.host}/ws${qs}`;
    setConnState('connecting', `Connecting to ${location.host}…`);

    try {
      ws = new WebSocket(wsUrl);
      ws.binaryType = 'arraybuffer';
    } catch (e) {
      scheduleReconnect('Socket error — retrying…');
      return;
    }

    ws.onopen = () => {
      reconnectDelay = 300;
      waitingForKeyframe = true;
      setConnState('connecting', 'Connected — waiting for 1080p60 keyframe…');
      sendControl({ type: 'request_keyframe' });
      clearInterval(pingTimer);
      pingTimer = setInterval(() => {
        sendControl({ type: 'ping', ts: performance.now(), rtt: Math.round(lastRtt) });
      }, 1500);
    };

    ws.onmessage = (ev) => {
      if (ev.data instanceof ArrayBuffer) {
        const type = new Uint8Array(ev.data, 0, 1)[0];
        if (type === TYPE_VIDEO) handleVideoPacket(ev.data);
        else if (type === TYPE_AUDIO) handleAudioPacket(ev.data);
      } else if (typeof ev.data === 'string') {
        try {
          const msg = JSON.parse(ev.data);
          if (msg.type === 'pong') {
            lastRtt = Math.max(0, performance.now() - msg.ts);
            statRtt.textContent = `${Math.round(lastRtt)} ms`;
          } else if (msg.type === 'hello') {
            if (msg.preset) presetSelect.value = msg.preset;
            if (msg.width && msg.height) statRes.textContent = `${msg.width}×${msg.height}`;
            if (msg.codec) statCodec.textContent = msg.codec;
            if (typeof msg.droppedFrames === 'number') lastServerDrops = msg.droppedFrames;
          } else if (msg.type === 'clipboard') {
            const clipText = document.getElementById('clipText');
            clipText.value = msg.text || '';
            if (navigator.clipboard && msg.text) {
              navigator.clipboard.writeText(msg.text).catch(() => {});
            }
            showToast('Clipboard synced from phone');
          } else if (msg.type === 'telemetry') {
            if (typeof msg.droppedFrames === 'number') lastServerDrops = msg.droppedFrames;
          }
        } catch (_) {}
      }
    };

    ws.onerror = () => {
      // onclose handles retry or PIN check
    };

    ws.onclose = (ev) => {
      clearInterval(pingTimer);
      destroyDecoder();
      if (ev.code === 1006 && !sessionPin) {
        // Probe /api/info to distinguish PIN lock from normal disconnect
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

  // Compute normalized [0..1] pointer coordinates relative to actual rendered video box (respects object-fit: contain)
  function getNormalizedPointer(e) {
    const rect = canvas.getBoundingClientRect();
    if (!canvas.width || !canvas.height || !rect.width || !rect.height) return null;

    if (canvas.classList.contains('fill')) {
      return {
        x: Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width)),
        y: Math.max(0, Math.min(1, (e.clientY - rect.top) / rect.height))
      };
    }

    const vidAspect = canvas.width / canvas.height;
    const boxAspect = rect.width / rect.height;
    let drawW = rect.width, drawH = rect.height, offX = 0, offY = 0;
    if (boxAspect > vidAspect) {
      drawW = rect.height * vidAspect;
      offX = (rect.width - drawW) / 2;
    } else {
      drawH = rect.width / vidAspect;
      offY = (rect.height - drawH) / 2;
    }
    const nx = (e.clientX - rect.left - offX) / drawW;
    const ny = (e.clientY - rect.top - offY) / drawH;
    return { x: Math.max(0, Math.min(1, nx)), y: Math.max(0, Math.min(1, ny)) };
  }

  canvas.addEventListener('contextmenu', (e) => e.preventDefault());

  canvas.addEventListener('pointerdown', (e) => {
    canvas.focus();
    if (e.button === 2) {
      sendControl({ type: 'action', action: 'back' });
      return;
    }
    if (e.button === 1) {
      e.preventDefault();
      sendControl({ type: 'action', action: 'home' });
      return;
    }
    const pt = getNormalizedPointer(e);
    if (!pt) return;
    pointerDown = true;
    downPos = pt;
    downTime = performance.now();
  });

  canvas.addEventListener('pointerup', (e) => {
    if (!pointerDown) return;
    pointerDown = false;
    const pt = getNormalizedPointer(e);
    if (!pt) return;
    const dx = pt.x - downPos.x;
    const dy = pt.y - downPos.y;
    const dist = Math.hypot(dx, dy);
    const dur = Math.max(20, Math.min(900, Math.round(performance.now() - downTime)));
    if (dist < 0.015) {
      sendControl({ type: 'tap', x: pt.x, y: pt.y, durationMs: dur > 380 ? dur : 45 });
    } else {
      sendControl({ type: 'swipe', x1: downPos.x, y1: downPos.y, x2: pt.x, y2: pt.y, durationMs: Math.max(90, dur) });
    }
  });

  canvas.addEventListener('wheel', (e) => {
    e.preventDefault();
    const now = performance.now();
    if (now - lastWheelSent < 70) return;
    lastWheelSent = now;
    const pt = getNormalizedPointer(e) || { x: 0.5, y: 0.5 };
    const dy = e.deltaY > 0 ? -0.18 : 0.18;
    const startY = Math.max(0.15, Math.min(0.85, pt.y));
    const endY = Math.max(0.05, Math.min(0.95, startY + dy));
    sendControl({ type: 'swipe', x1: pt.x, y1: startY, x2: pt.x, y2: endY, durationMs: 140 });
  }, { passive: false });

  canvas.addEventListener('keydown', (e) => {
    if (e.target.tagName === 'INPUT' || e.target.tagName === 'TEXTAREA') return;
    if (e.key === 'Escape') {
      sendControl({ type: 'action', action: 'back' });
      return;
    }
    if (e.key === 'Enter') {
      e.preventDefault();
      sendControl({ type: 'key', key: 'ENTER' });
      return;
    }
    if (e.key === 'Backspace') {
      e.preventDefault();
      sendControl({ type: 'key', key: 'BACKSPACE' });
      return;
    }
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'v') {
      navigator.clipboard.readText().then((txt) => {
        if (txt) sendControl({ type: 'text', text: txt });
      }).catch(() => {});
      return;
    }
    if (e.key.length === 1 && !e.ctrlKey && !e.metaKey && !e.altKey) {
      e.preventDefault();
      sendControl({ type: 'text', text: e.key });
    }
  });

  // Toolbar controls
  presetSelect.addEventListener('change', () => {
    sendControl({ type: 'preset', preset: presetSelect.value });
    showToast(`Switched quality to ${presetSelect.options[presetSelect.selectedIndex].text}`);
  });

  document.getElementById('btnAudio').addEventListener('click', (e) => {
    audioEnabled = !audioEnabled;
    if (audioEnabled && !audioCtx) {
      audioCtx = new (window.AudioContext || window.webkitAudioContext)({ sampleRate: 48000 });
    }
    if (audioCtx && audioEnabled && audioCtx.state === 'suspended') audioCtx.resume();
    e.currentTarget.textContent = audioEnabled ? '🔊' : '🔇';
    e.currentTarget.classList.toggle('active', audioEnabled);
    showToast(audioEnabled ? 'Phone audio enabled' : 'Phone audio muted');
  });

  document.getElementById('btnKeyframe').addEventListener('click', () => {
    waitingForKeyframe = true;
    sendControl({ type: 'request_keyframe' });
    showToast('Requested fresh 1080p keyframe');
  });

  document.getElementById('btnScale').addEventListener('click', () => {
    canvas.classList.toggle('fill');
  });

  document.getElementById('btnFullscreen').addEventListener('click', () => {
    if (!document.fullscreenElement) {
      document.documentElement.requestFullscreen().catch(() => {});
    } else {
      document.exitFullscreen().catch(() => {});
    }
  });

  document.getElementById('btnShot').addEventListener('click', () => {
    if (!canvas.width) return;
    const link = document.createElement('a');
    link.download = `DexPro-${canvas.width}x${canvas.height}-${Date.now()}.png`;
    link.href = canvas.toDataURL('image/png');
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
        .then((data) => {
          allApps = data.apps || [];
          renderApps(appSearch.value);
        })
        .catch(() => showToast('Failed to load phone apps'));
    }
  });
  document.getElementById('closeApps').addEventListener('click', () => appsDrawer.classList.add('hidden'));
  appSearch.addEventListener('input', () => renderApps(appSearch.value));

  // Clipboard sync drawer
  const clipPanel = document.getElementById('clipPanel');
  const clipText = document.getElementById('clipText');
  document.getElementById('btnClipboard').addEventListener('click', () => clipPanel.classList.toggle('hidden'));
  document.getElementById('closeClip').addEventListener('click', () => clipPanel.classList.add('hidden'));
  document.getElementById('btnClipPush').addEventListener('click', () => {
    sendControl({ type: 'clipboard_push', text: clipText.value });
    showToast('Clipboard sent to phone');
  });
  document.getElementById('btnClipPull').addEventListener('click', () => {
    sendControl({ type: 'clipboard_pull' });
  });

  // File upload (button + drag & drop)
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
      } catch (e) {
        showToast(`Upload error: ${file.name}`);
      }
    }
    fileInput.value = '';
  }

  window.addEventListener('dragover', (e) => {
    e.preventDefault();
    dropOverlay.classList.remove('hidden');
  });
  window.addEventListener('dragleave', (e) => {
    if (e.relatedTarget === null) dropOverlay.classList.add('hidden');
  });
  window.addEventListener('drop', (e) => {
    e.preventDefault();
    dropOverlay.classList.add('hidden');
    if (e.dataTransfer.files.length) uploadFiles(e.dataTransfer.files);
  });

  // Fullscreen idle toolbar dimming
  let idleTimer = null;
  window.addEventListener('mousemove', () => {
    document.body.classList.remove('fullscreen-idle');
    clearTimeout(idleTimer);
    if (document.fullscreenElement) {
      idleTimer = setTimeout(() => document.body.classList.add('fullscreen-idle'), 2600);
    }
  });

  // Live telemetry HUD refresh every 1s
  setInterval(() => {
    const now = performance.now();
    const elapsedSec = Math.max(0.25, (now - statsWindowStart) / 1000);
    const fps = Math.round(renderedFramesWindow / elapsedSec);
    const mbps = (receivedBytesWindow * 8) / (elapsedSec * 1_000_000);
    statFps.textContent = `${fps} fps`;
    statBitrate.textContent = `${mbps.toFixed(1)} Mbps`;
    statDrops.textContent = `drop ${droppedFramesTotal + lastServerDrops}`;
    renderedFramesWindow = 0;
    receivedBytesWindow = 0;
    statsWindowStart = now;
  }, 1000);

  connect();
})();
