export type HubConnectionStatus = 'disconnected' | 'connecting' | 'connected' | 'reconnecting';

export interface HubDevice {
  id: string;
  name: string;
  kind: 'phone' | 'desktop' | 'computer' | 'web' | 'agent' | string;
  os: string;
  version: string;
  online: boolean;
  actions: string[];
}

export interface HoldItem {
  id: string;
  thread: string;
  surface: string;
  by: 'user' | 'agent' | string;
  reason: string;
  status: 'on' | 'off';
  ts: number;
}

export interface AuditItem {
  id: string;
  toolId: string;
  target: string;
  risk: 'LOW' | 'MEDIUM' | 'HIGH' | 'CRITICAL' | string;
  decision: string;
  outcome: string;
  redactedSecretCount: number;
  timestampMs: number;
}

export interface MemoryRecord {
  id: string;
  key: string;
  value: string;
  category: string;
}
