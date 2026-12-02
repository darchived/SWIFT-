export function buildWebHelloFrame(
  deviceId: string,
  deviceName?: string,
  authKey?: string
): {
  type: 'hello';
  key?: string;
  device: {
    id: string;
    name: string;
    kind: 'web';
    os: string;
    version: string;
    actions: string[];
  };
}

export function buildCallFrame(
  targetDeviceId: string,
  action: string,
  args?: Record<string, unknown>,
  callId?: string
): {
  type: 'call';
  id: string;
  to: string;
  action: string;
  args: Record<string, unknown>;
}

export function sortDevicesForDisplay<T extends { id: string; name?: string; online?: boolean }>(
  devices: T[]
): T[]

export function redactConsoleText(raw: string): string
