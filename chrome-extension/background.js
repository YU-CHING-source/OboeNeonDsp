// MV3 Background Service Worker: coordinates tabCapture, Offscreen DSP Document, and popup state

let activeTabId = null;
let activeTabTitle = '';

async function ensureOffscreenDocument() {
  const offscreenUrl = chrome.runtime.getURL('offscreen.html');
  const contexts = await chrome.runtime.getContexts({
    contextTypes: ['OFFSCREEN_DOCUMENT'],
    documentUrls: [offscreenUrl]
  });
  if (contexts.length > 0) return;

  await chrome.offscreen.createDocument({
    url: 'offscreen.html',
    reasons: ['USER_MEDIA'],
    justification: 'Real-time 16-Band per-channel IIR DSP audio processing for browser streaming tabs'
  });
}

async function updateBadge(connected) {
  await chrome.action.setBadgeText({ text: connected ? 'DSP' : '' });
  if (connected) {
    await chrome.action.setBadgeBackgroundColor({ color: '#10B981' });
  }
}

chrome.tabs.onRemoved.addListener(async (tabId) => {
  if (tabId === activeTabId) {
    activeTabId = null;
    activeTabTitle = '';
    await updateBadge(false);
    try {
      await chrome.runtime.sendMessage({ target: 'offscreen', type: 'STOP_CAPTURE' });
    } catch (_) {
      // Offscreen document may not exist
    }
  }
});

chrome.runtime.onMessage.addListener((msg, _sender, sendResponse) => {
  if (!msg || msg.target !== 'background') return false;

  (async () => {
    try {
      if (msg.type === 'GET_STATUS') {
        sendResponse({
          ok: true,
          connected: activeTabId !== null,
          activeTabId,
          activeTabTitle
        });
        return;
      }

      if (msg.type === 'START_TAB_CAPTURE') {
        const { tabId, tabTitle, config } = msg;
        await ensureOffscreenDocument();

        const streamId = await new Promise((resolve, reject) => {
          chrome.tabCapture.getMediaStreamId({ targetTabId: tabId }, (id) => {
            if (chrome.runtime.lastError || !id) {
              reject(new Error(chrome.runtime.lastError?.message || '無法取得分頁音訊串流'));
            } else {
              resolve(id);
            }
          });
        });

        const res = await chrome.runtime.sendMessage({
          target: 'offscreen',
          type: 'START_CAPTURE',
          streamId,
          config
        });

        if (res && res.ok) {
          activeTabId = tabId;
          activeTabTitle = tabTitle || '目前分頁';
          await updateBadge(true);
          sendResponse({
            ok: true,
            activeTabId,
            activeTabTitle,
            sampleRate: res.sampleRate
          });
        } else {
          sendResponse({ ok: false, error: res?.error || '啟動音訊處理器失敗' });
        }
        return;
      }

      if (msg.type === 'STOP_TAB_CAPTURE') {
        try {
          await chrome.runtime.sendMessage({ target: 'offscreen', type: 'STOP_CAPTURE' });
        } catch (_) {}
        activeTabId = null;
        activeTabTitle = '';
        await updateBadge(false);
        sendResponse({ ok: true });
        return;
      }

      if (msg.type === 'UPDATE_DSP_CONFIG') {
        await chrome.storage.local.set({ dspConfig: msg.config });
        if (activeTabId !== null) {
          try {
            await chrome.runtime.sendMessage({
              target: 'offscreen',
              type: 'APPLY_CONFIG',
              config: msg.config
            });
          } catch (_) {}
        }
        sendResponse({ ok: true });
        return;
      }

      if (msg.type === 'GET_METERS') {
        if (activeTabId === null) {
          sendResponse({ ok: true, connected: false, leftPeak: 0, rightPeak: 0, sampleRate: 48000 });
          return;
        }
        try {
          const res = await chrome.runtime.sendMessage({ target: 'offscreen', type: 'GET_METERS' });
          sendResponse({ ok: true, connected: true, ...res });
        } catch (_) {
          sendResponse({ ok: true, connected: false, leftPeak: 0, rightPeak: 0, sampleRate: 48000 });
        }
        return;
      }
    } catch (err) {
      sendResponse({ ok: false, error: err?.message || String(err) });
    }
  })();

  return true; // keep async message channel open
});
