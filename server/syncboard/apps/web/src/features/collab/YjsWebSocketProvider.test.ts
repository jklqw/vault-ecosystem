import * as decoding from 'lib0/decoding';
import * as Y from 'yjs';
import {
  decodeEncryptedWsFrame,
  decryptBoardUpdate,
  encodeEncryptedWsFrame,
  encryptBoardUpdate,
  generateBoardKey,
} from '@syncboard/shared';
import { describe, expect, it } from 'vitest';
import { buildSyncStep2Reply } from './YjsWebSocketProvider';

describe('buildSyncStep2Reply', () => {
  it('frames only the CRDT diff with one MSG_SYNC envelope', () => {
    const doc = new Y.Doc();
    doc.getText('code').insert(0, 'const answer = 42;');

    const frame = buildSyncStep2Reply(doc, Y.encodeStateVector(new Y.Doc()));
    expect(frame).not.toBeNull();

    const decoder = decoding.createDecoder(frame!);
    expect(decoding.readVarUint(decoder)).toBe(0); // MSG_SYNC
    expect(decoding.readVarUint(decoder)).toBe(1); // syncStep2
    const payload = decoding.readVarUint8Array(decoder);
    expect(decoding.hasContent(decoder)).toBe(false);

    const target = new Y.Doc();
    Y.applyUpdate(target, payload); // must be a valid Yjs update, not an awareness frame
    expect(target.getText('code').toString()).toBe('const answer = 42;');
  });

  it('returns null when the peer already has everything', () => {
    const doc = new Y.Doc();
    doc.getMap('codeMeta').set('language', 'typescript');
    expect(buildSyncStep2Reply(doc, Y.encodeStateVector(doc))).toBeNull();
  });

  it('round-trips client-side encrypted Yjs updates without exposing plaintext on the wire', async () => {
    const source = new Y.Doc();
    source.getText('code').insert(0, 'secret e2ee collaborative content');
    const rawUpdate = Y.encodeStateAsUpdate(source);
    const boardKey = generateBoardKey();

    const env = await encryptBoardUpdate('board_e2ee', rawUpdate, boardKey, 'upd_e2ee_1');
    const frame = encodeEncryptedWsFrame(env);
    const wireText = new TextDecoder().decode(frame);
    expect(wireText).not.toContain('secret e2ee');

    const decoded = decodeEncryptedWsFrame(frame);
    expect(decoded).not.toBeNull();
    const decrypted = await decryptBoardUpdate(decoded!, boardKey, 'board_e2ee');
    const target = new Y.Doc();
    Y.applyUpdate(target, decrypted);
    expect(target.getText('code').toString()).toBe('secret e2ee collaborative content');
  });
});
