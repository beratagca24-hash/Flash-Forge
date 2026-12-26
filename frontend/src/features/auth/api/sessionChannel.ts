const CHANNEL_NAME = 'flashforge-session';
const MESSAGE = 'changed';

let channel: BroadcastChannel | undefined;

/**
 * Tells the other tabs that the user of the shared session cookie changed. The message says nothing
 * about the user; the others ask the backend. Does nothing where BroadcastChannel is missing: other
 * tabs then notice the change when they become visible again.
 */
export function announceSessionChange(): void {
  channel?.postMessage(MESSAGE);
}

/** Opens the channel and returns the function that closes it. */
export function openSessionChannel(onChange: () => void): () => void {
  if (typeof BroadcastChannel === 'undefined') {
    return () => undefined;
  }
  const opened = new BroadcastChannel(CHANNEL_NAME);
  opened.onmessage = onChange;
  channel = opened;
  return () => {
    opened.close();
    if (channel === opened) {
      channel = undefined;
    }
  };
}
