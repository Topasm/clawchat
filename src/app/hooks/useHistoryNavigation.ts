import { useCallback, useEffect, useRef, useState } from 'react';
import { useLocation, useNavigate, useNavigationType } from 'react-router-dom';

/** Where this entry sits in the app's own history; the router numbers them. */
function historyIndex(): number {
  const state = window.history.state as { idx?: unknown } | null;
  return typeof state?.idx === 'number' ? state.idx : 0;
}

/**
 * Back and forward for the sidebar. The desktop window has no browser buttons,
 * so this says which way there is somewhere to go and goes there.
 */
export default function useHistoryNavigation() {
  const location = useLocation();
  const navigate = useNavigate();
  const navigationType = useNavigationType();
  const newest = useRef(0);
  const [can, setCan] = useState({ back: false, forward: false });
  useEffect(() => {
    const index = historyIndex();
    // A new page drops whatever was ahead of it; moving about keeps it.
    newest.current = navigationType === 'PUSH' ? index : Math.max(newest.current, index);
    const next = { back: index > 0, forward: index < newest.current };
    setCan((current) =>
      current.back === next.back && current.forward === next.forward ? current : next,
    );
  }, [location, navigationType]);
  const goBack = useCallback(() => navigate(-1), [navigate]);
  const goForward = useCallback(() => navigate(1), [navigate]);
  return { canGoBack: can.back, canGoForward: can.forward, goBack, goForward };
}
