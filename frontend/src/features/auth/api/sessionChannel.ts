const CHANNEL_NAME = 'flashforge-session';

/** A session that ended by itself is only a change: see keepsActionsOf. */
export type SessionChange = 'changed' | 'logout';

let channel: BroadcastChannel | undefined;

/**
 * Tells the other tabs that the user of the shared session cookie changed. The message says nothing
 * about the user; the others ask the backend. Does nothing where BroadcastChannel is missing: other
 * tabs then notice the change when they become visible again.
 */
export function announceSessionChange(change: SessionChange = 'changed'): void {
  channel?.postMessage(change);
}

/** Opens the channel and returns the function that closes it. */
export function openSessionChannel(onChange: (change: SessionChange) => void): () => void {
  if (typeof BroadcastChannel === 'undefined') {
    return () => undefined;
  }
  const opened = new BroadcastChannel(CHANNEL_NAME);
  opened.onmessage = ({ data }) => onChange(data === 'logout' ? 'logout' : 'changed');
  channel = opened;
  return () => {
    opened.close();
    if (channel === opened) {
      channel = undefined;
    }
  };
}
