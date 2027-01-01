import { beforeEach, describe, expect, it, vi } from 'vitest';
import apiClient from '../../services/apiClient';
import { connectSSE } from '../../services/sseClient';
import { useAuthStore } from '../useAuthStore';
import { useChatStore } from '../useChatStore';

vi.mock('../../services/apiClient', () => ({ default: { post: vi.fn() } }));
vi.mock('../../services/sseClient', () => ({ connectSSE: vi.fn() }));

const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;

describe('the sender timezone', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    useAuthStore.setState({ serverUrl: 'http://home', token: 't', healthOK: true });
  });

  it('goes with a message sent for a WebSocket reply', async () => {
    vi.mocked(apiClient.post).mockResolvedValue({ data: { message_id: 'msg_1' } });
    useAuthStore.setState({ connectionStatus: 'connected' });

    await useChatStore.getState().sendMessageStreaming('conv_1', 'hi');

    expect(apiClient.post).toHaveBeenCalledWith(
      '/chat/send',
      expect.objectContaining({ content: 'hi', timezone: zone }),
    );
  });

  it('goes with a message sent over SSE', () => {
    vi.mocked(connectSSE).mockReturnValue(new AbortController());
    useAuthStore.setState({ connectionStatus: 'disconnected' });

    void useChatStore.getState().sendMessageStreaming('conv_1', 'hi');

    expect(vi.mocked(connectSSE).mock.calls[0][1]).toMatchObject({ content: 'hi', timezone: zone });
  });
});
