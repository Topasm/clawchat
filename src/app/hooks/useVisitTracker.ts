import { useEffect } from 'react';
import { useVisitStore } from '../stores/useVisitStore';

const HEARTBEAT_MS = 5 * 60 * 1000;

/** Note when someone is at this window; an open but unattended one does not count. */
export default function useVisitTracker() {
  useEffect(() => {
    const touchIfHere = () => {
      if (document.visibilityState === 'visible' && document.hasFocus()) {
        useVisitStore.getState().touch();
      }
    };
    touchIfHere();
    window.addEventListener('focus', touchIfHere);
    document.addEventListener('visibilitychange', touchIfHere);
    const heartbeat = window.setInterval(touchIfHere, HEARTBEAT_MS);
    return () => {
      window.removeEventListener('focus', touchIfHere);
      document.removeEventListener('visibilitychange', touchIfHere);
      window.clearInterval(heartbeat);
    };
  }, []);
}
