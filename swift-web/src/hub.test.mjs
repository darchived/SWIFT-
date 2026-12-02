import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildCallFrame,
  buildWebHelloFrame,
  redactConsoleText,
  sortDevicesForDisplay,
} from './hubCore.mjs';

test('buildWebHelloFrame enforces caller-only web device shape', () => {
  const frame = buildWebHelloFrame('web_abc123', 'My Browser', 'sw_tok_123');
  assert.equal(frame.type, 'hello');
  assert.equal(frame.device.kind, 'web');
  assert.deepEqual(frame.device.actions, []);
  assert.equal(frame.key, 'sw_tok_123');
});

test('buildCallFrame builds valid relay call frame', () => {
  const frame = buildCallFrame('desktop', 'desktop_screenshot', { quality: 80 }, 'c_1');
  assert.deepEqual(frame, {
    type: 'call',
    id: 'c_1',
    to: 'desktop',
    action: 'desktop_screenshot',
    args: { quality: 80 },
  });
});

test('sortDevicesForDisplay prioritizes online devices alphabetically', () => {
  const sorted = sortDevicesForDisplay([
    { id: '1', name: 'Work PC', online: false },
    { id: '2', name: 'Pixel 9', online: true },
    { id: '3', name: 'Desktop Main', online: true },
  ]);
  assert.deepEqual(
    sorted.map((d) => d.id),
    ['3', '2', '1']
  );
});

test('redactConsoleText scrubs secret patterns cleanly', () => {
  const out = redactConsoleText('Auth: Bearer mySecretToken12345 and sk-abcdefghijklmnopqrstuv');
  assert.ok(!out.includes('mySecretToken12345'));
  assert.ok(!out.includes('sk-abcdefghijklmnopqrstuv'));
  assert.ok(out.includes('[REDACTED_SECRET]'));
});
