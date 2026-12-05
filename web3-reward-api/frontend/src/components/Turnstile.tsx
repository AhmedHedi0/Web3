import { useEffect, useRef, useState } from 'react';

const SCRIPT_URL = 'https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit';
// Cloudflare's always-pass test key for local development. The backend's real secret rejects its tokens,
// so a production build without VITE_TURNSTILE_SITE_KEY fails closed.
const SITE_KEY = import.meta.env.VITE_TURNSTILE_SITE_KEY || '1x00000000000000000000AA';

interface TurnstileApi {
  render(container: HTMLElement, options: Record<string, unknown>): string;
  remove(widgetId: string): void;
}

declare global {
  interface Window {
    turnstile?: TurnstileApi;
  }
}

let scriptLoad: Promise<TurnstileApi> | undefined;

const loadTurnstile = () => {
  scriptLoad ??= new Promise((resolve, reject) => {
    const script = document.createElement('script');
    script.src = SCRIPT_URL;
    script.async = true;
    script.onload = () => (window.turnstile ? resolve(window.turnstile) : reject(new Error('Turnstile did not load.')));
    script.onerror = () => reject(new Error('Turnstile did not load.'));
    document.head.appendChild(script);
  });
  return scriptLoad;
};

/** Renders a Turnstile challenge and reports its token, or null while there is no valid token. */
export const Turnstile = ({ onToken }: { onToken: (token: string | null) => void }) => {
  const container = useRef<HTMLDivElement>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let widgetId: string | undefined;
    let unmounted = false;
    loadTurnstile().then(
      (turnstile) => {
        if (unmounted || !container.current) return;
        widgetId = turnstile.render(container.current, {
          sitekey: SITE_KEY,
          callback: (token: string) => onToken(token),
          'expired-callback': () => onToken(null),
          'error-callback': () => onToken(null),
        });
      },
      () => setFailed(true),
    );
    return () => {
      unmounted = true;
      if (widgetId) window.turnstile?.remove(widgetId);
    };
  }, [onToken]);

  return (
    <div className="input-group">
      <div ref={container} />
      {failed && <p className="message error">The verification check could not load. Disable content blockers and reload the page.</p>}
    </div>
  );
};
