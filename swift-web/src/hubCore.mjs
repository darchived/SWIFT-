/**
 * Shared ESM protocol helpers for SWIFT Web Console & Node test verification.
 */

export function buildWebHelloFrame(deviceId, deviceName = 'SWIFT Web Console', authKey = '') {
  const frame = {
    type: 'hello',
    device: {
      id: deviceId,
      name: deviceName,
      kind: 'web',
      os: 'Browser',
      version: '3.4.0',
      actions: [],
    },
  };
  if (authKey && authKey.trim()) {
    frame.key = authKey.trim();
  }
  return frame;
}

export function buildCallFrame(targetDeviceId, action, args = {}, callId = undefined) {
  const id = callId || `web_${Math.random().toString(16).slice(2, 10)}`;
  return {
    type: 'call',
    id,
    to: targetDeviceId,
    action,
    args,
  };
}

export function sortDevicesForDisplay(devices) {
  return [...(devices || [])].sort((a, b) => {
    if (Boolean(a.online) !== Boolean(b.online)) {
      return a.online ? -1 : 1;
    }
    return String(a.name || a.id).localeCompare(String(b.name || b.id));
  });
}

export function redactConsoleText(raw) {
  if (!raw) return '';
  return String(raw)
    .replace(/AIza[0-9A-Za-z\-_]{30,}/g, '[REDACTED_SECRET]')
    .replace(/sk-[A-Za-z0-9\-_]{20,}/g, '[REDACTED_SECRET]')
    .replace(/ghp_[A-Za-z0-9]{20,}/g, '[REDACTED_SECRET]')
    .replace(/(bearer\s+)[A-Za-z0-9\-._~+/]+=*/gi, '$1[REDACTED_SECRET]');
}
