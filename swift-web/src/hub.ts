import {
  buildCallFrame,
  buildWebHelloFrame,
  redactConsoleText,
  sortDevicesForDisplay,
} from './hubCore.mjs';
import type { HubConnectionStatus, HubDevice } from './types';

export { buildCallFrame, buildWebHelloFrame, redactConsoleText, sortDevicesForDisplay };

export interface HubClientCallbacks {
  onStatus: (status: HubConnectionStatus) => void;
  onDevices: (devices: HubDevice[]) => void;
  onEvent: (summary: string) => void;
}

export class SwiftHubWebClient {
  private ws: WebSocket | null = null;
  private readonly deviceId = `web_${crypto.randomUUID().slice(0, 8)}`;

  connect(wsUrl: string, token: string, callbacks: HubClientCallbacks): void {
    this.disconnect();
    callbacks.onStatus('connecting');
    const socket = new WebSocket(wsUrl);
    this.ws = socket;

    socket.onopen = () => {
      socket.send(JSON.stringify(buildWebHelloFrame(this.deviceId, 'SWIFT Web Console', token)));
    };

    socket.onmessage = (evt) => {
      try {
        const frame = JSON.parse(String(evt.data));
        if (frame.type === 'welcome') {
          callbacks.onStatus('connected');
          callbacks.onDevices(sortDevicesForDisplay(frame.devices || []));
          callbacks.onEvent(`Connected to ${frame.server?.product || 'SWIFT Relay'}`);
        } else if (frame.type === 'devices') {
          callbacks.onDevices(sortDevicesForDisplay(frame.devices || []));
        } else if (frame.type === 'result') {
          const msg = frame.ok
            ? frame.body?.message || JSON.stringify(frame.body || {})
            : frame.message || frame.error || 'Call failed';
          callbacks.onEvent(redactConsoleText(msg));
        } else if (frame.type === 'error') {
          callbacks.onEvent(`Relay notice (${frame.code}): ${frame.message}`);
        }
      } catch {
        // Ignore malformed frame
      }
    };

    socket.onclose = () => {
      callbacks.onStatus('disconnected');
    };

    socket.onerror = () => {
      callbacks.onStatus('reconnecting');
    };
  }

  sendCall(targetDeviceId: string, action: string, args: Record<string, unknown> = {}): boolean {
    if (!this.ws || this.ws.readyState !== WebSocket.OPEN) return false;
    this.ws.send(JSON.stringify(buildCallFrame(targetDeviceId, action, args)));
    return true;
  }

  disconnect(): void {
    if (this.ws) {
      this.ws.close(1000, 'Console disconnect');
      this.ws = null;
    }
  }
}
