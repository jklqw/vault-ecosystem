import { encodeEncryptedWsFrame, encryptBoardUpdate, generateBoardKey } from '@syncboard/shared';
import { Role } from '../../common/constants/roles';
import { classifyYjsMessage, decideYjsMessageAllowance } from './rbac-filter';

describe('RBAC filter for encrypted-update frames (Phase 5)', () => {
  it('classifies MSG_ENCRYPTED_UPDATE (4) as a write and enforces EDITOR+ role', async () => {
    const boardKey = generateBoardKey();
    const env = await encryptBoardUpdate('board_1', new Uint8Array([1, 2, 3, 4]), boardKey, 'u1');
    const frame = encodeEncryptedWsFrame(env);

    const classified = classifyYjsMessage(frame);
    expect(classified).not.toBeNull();
    expect(classified!.opcode).toBe(4);
    expect(classified!.kind).toBe('encrypted-update');
    expect(classified!.isWrite).toBe(true);

    expect(decideYjsMessageAllowance(Role.VIEWER, classified!).allow).toBe(false);
    expect(decideYjsMessageAllowance(Role.COMMENTER, classified!).allow).toBe(false);
    expect(decideYjsMessageAllowance(Role.EDITOR, classified!).allow).toBe(true);
    expect(decideYjsMessageAllowance(Role.OWNER, classified!).allow).toBe(true);
  });
});
