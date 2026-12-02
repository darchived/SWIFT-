import React, { useMemo, useRef, useState } from 'react';
import { SwiftHubWebClient, redactConsoleText } from './hub';
import type { AuditItem, HoldItem, HubConnectionStatus, HubDevice, MemoryRecord } from './types';

type Tab = 'fleet' | 'memory' | 'security';

export function App() {
  const clientRef = useRef<SwiftHubWebClient | null>(null);
  const [tab, setTab] = useState<Tab>('fleet');
  const [relayUrl, setRelayUrl] = useState('ws://127.0.0.1:8765/v1/hub');
  const [relayToken, setRelayToken] = useState('');
  const [status, setStatus] = useState<HubConnectionStatus>('disconnected');
  const [devices, setDevices] = useState<HubDevice[]>([]);
  const [targetId, setTargetId] = useState('desktop');
  const [actionName, setActionName] = useState('info');
  const [actionArg, setActionArg] = useState('');
  const [events, setEvents] = useState<string[]>([
    'SWIFT Web Console ready. Connect to a local or cloud SWIFT Hub Relay to view paired devices.',
  ]);
  const [holds, setHolds] = useState<HoldItem[]>([]);
  const [memories, setMemories] = useState<MemoryRecord[]>([
    { id: 'm1', key: 'assistant_identity', value: 'SWIFT v3.4.0 on nanoMuse core', category: 'SYSTEM' },
  ]);
  const [auditEntries, setAuditEntries] = useState<AuditItem[]>([
    {
      id: 'a1',
      toolId: 'hub_console_init',
      target: 'browser',
      risk: 'LOW',
      decision: 'ALLOW',
      outcome: 'Console booted under SWIFT Sentinel redaction.',
      redactedSecretCount: 0,
      timestampMs: Date.now(),
    },
  ]);

  const activeHolds = useMemo(() => holds.filter((h) => h.status === 'on'), [holds]);

  function getClient(): SwiftHubWebClient {
    if (!clientRef.current) {
      clientRef.current = new SwiftHubWebClient();
    }
    return clientRef.current;
  }

  function appendEvent(line: string) {
    const clean = redactConsoleText(line);
    setEvents((prev) => [clean, ...prev].slice(0, 40));
  }

  function handleConnect() {
    getClient().connect(relayUrl.trim(), relayToken.trim(), {
      onStatus: setStatus,
      onDevices: setDevices,
      onEvent: appendEvent,
    });
  }

  function handleDisconnect() {
    getClient().disconnect();
    setStatus('disconnected');
  }

  function handleDispatch(e: React.FormEvent) {
    e.preventDefault();
    const ok = getClient().sendCall(targetId.trim(), actionName.trim(), actionArg ? { arg: actionArg } : {});
    if (ok) {
      appendEvent(`Dispatched '${actionName}' to ${targetId}`);
      setAuditEntries((prev) => [
        {
          id: `aud_${Date.now()}`,
          toolId: actionName,
          target: targetId,
          risk: 'MEDIUM',
          decision: 'ALLOW',
          outcome: `Forwarded via Hub Relay (${redactConsoleText(actionArg || 'no args')})`,
          redactedSecretCount: 0,
          timestampMs: Date.now(),
        },
        ...prev,
      ]);
    } else {
      appendEvent('Connect to a SWIFT Hub Relay before sending cross-device calls.');
    }
  }

  function requestTakeoverHold() {
    const item: HoldItem = {
      id: `hold_${Date.now()}`,
      thread: 'console',
      surface: 'desktop',
      by: 'user',
      reason: 'User paused autonomous actions via Web Console.',
      status: 'on',
      ts: Date.now(),
    };
    setHolds((prev) => [item, ...prev]);
    appendEvent('Opened manual Takeover Hold on desktop automation.');
  }

  function releaseHold(id: string) {
    setHolds((prev) => prev.map((h) => (h.id === id ? { ...h, status: 'off' } : h)));
    appendEvent(`Released hold ${id}; SWIFT automation may resume.`);
  }

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="brand">
          <img src="/swift-logo.png" alt="SWIFT Logo" />
          <div>
            <h1>SWIFT CONSOLE</h1>
            <span>v3.4.0 · Powered by nanoMuse Open-Source Core</span>
          </div>
        </div>
        <div className="status-pill">
          <span>Relay:</span>
          <strong>{status.toUpperCase()}</strong>
        </div>
      </header>

      <nav className="nav-tabs">
        <button className={`tab-btn ${tab === 'fleet' ? 'active' : ''}`} onClick={() => setTab('fleet')}>
          Device Fleet &amp; Holds
        </button>
        <button className={`tab-btn ${tab === 'memory' ? 'active' : ''}`} onClick={() => setTab('memory')}>
          Memory &amp; Portability
        </button>
        <button className={`tab-btn ${tab === 'security' ? 'active' : ''}`} onClick={() => setTab('security')}>
          Sentinel Audit
        </button>
      </nav>

      {activeHolds.map((hold) => (
        <div key={hold.id} className="hold-banner">
          <div>
            <strong>Hold Active ({hold.surface})</strong>
            <div className="muted">{hold.reason}</div>
          </div>
          <button className="primary" onClick={() => releaseHold(hold.id)}>
            Resume SWIFT
          </button>
        </div>
      ))}

      {tab === 'fleet' && (
        <div className="card-grid">
          <section className="card">
            <h2>Hub Relay Connection</h2>
            <div className="input-row">
              <input
                style={{ flex: 1, minWidth: 200 }}
                value={relayUrl}
                onChange={(e) => setRelayUrl(e.target.value)}
                placeholder="wss://relay.example.com/v1/hub"
              />
              <input
                style={{ width: 170 }}
                type="password"
                value={relayToken}
                onChange={(e) => setRelayToken(e.target.value)}
                placeholder="Pairing token"
              />
            </div>
            <div className="input-row" style={{ marginTop: 12 }}>
              <button className="primary" onClick={handleConnect}>
                Connect Relay
              </button>
              <button className="secondary" onClick={handleDisconnect}>
                Disconnect
              </button>
              <button className="secondary" onClick={requestTakeoverHold}>
                Take Over Hold
              </button>
            </div>
            <div style={{ marginTop: 16 }}>
              <div className="muted">Connected Devices ({devices.length})</div>
              {devices.length === 0 ? (
                <p className="muted">No devices announced yet.</p>
              ) : (
                devices.map((dev) => (
                  <div key={dev.id} className="list-item">
                    <div>
                      <strong>{dev.name}</strong>
                      <div className="muted">
                        {dev.kind} · {dev.os || 'OS'} · v{dev.version}
                      </div>
                    </div>
                    <span className={`badge ${dev.online ? 'online' : ''}`}>
                      {dev.online ? 'Online' : 'Offline'}
                    </span>
                  </div>
                ))
              )}
            </div>
          </section>

          <section className="card">
            <h2>Cross-Device Command Dispatch</h2>
            <form onSubmit={handleDispatch} className="input-row">
              <input
                value={targetId}
                onChange={(e) => setTargetId(e.target.value)}
                placeholder="Target ID or kind (desktop / phone)"
                style={{ flex: 1 }}
              />
              <select value={actionName} onChange={(e) => setActionName(e.target.value)}>
                <option value="info">info</option>
                <option value="desktop_screenshot">desktop_screenshot</option>
                <option value="desktop_windows">desktop_windows</option>
                <option value="notify">notify</option>
                <option value="open_app">open_app</option>
              </select>
              <input
                value={actionArg}
                onChange={(e) => setActionArg(e.target.value)}
                placeholder="Optional argument"
                style={{ width: '100%' }}
              />
              <button type="submit" className="primary">
                Send Hub Call
              </button>
            </form>
            <div style={{ marginTop: 16 }}>
              <div className="muted">Live Relay Event Stream</div>
              {events.map((line, i) => (
                <div key={i} className="list-item" style={{ fontSize: 13 }}>
                  {line}
                </div>
              ))}
            </div>
          </section>
        </div>
      )}

      {tab === 'memory' && (
        <section className="card">
          <h2>Portable Memory Snapshot (JSON)</h2>
          <p className="muted">
            Memories captured by SWIFT Android, Windows Companion, and `swift-agent` synchronize using portable JSON
            exports with 25-step rollback snapshots.
          </p>
          <textarea
            readOnly
            rows={10}
            style={{ width: '100%', fontFamily: 'monospace' }}
            value={JSON.stringify({ product: 'SWIFT', version: '3.4.0', memories }, null, 2)}
          />
          <div style={{ marginTop: 12 }}>
            <button
              className="secondary"
              onClick={() =>
                setMemories((prev) => [
                  ...prev,
                  {
                    id: `m_${Date.now()}`,
                    key: 'preferred_console',
                    value: 'SWIFT Dark Glass Console',
                    category: 'PREFERENCE',
                  },
                ])
              }
            >
              Add Sample Note
            </button>
          </div>
        </section>
      )}

      {tab === 'security' && (
        <section className="card">
          <h2>SWIFT Sentinel Audit Log</h2>
          {auditEntries.map((item) => (
            <div key={item.id} className="list-item">
              <div>
                <strong>{item.toolId}</strong> → <span className="muted">{item.target}</span>
                <div className="muted">{item.outcome}</div>
              </div>
              <span className="badge">
                {item.risk} · {item.decision}
              </span>
            </div>
          ))}
        </section>
      )}

      <footer className="footer">
        <span>SWIFT · Creator: St3rLight · Developers: Akalali Devs · Contributors: Bash Group</span>
        <span>Licensed under GNU GPL v3.0 or later · Built on nanoMuse</span>
      </footer>
    </div>
  );
}

export default App;
