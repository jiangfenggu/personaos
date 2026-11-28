import { useRef } from 'react';

/** Keep a key after a lost response. Changed parameters or a successful acceptance
 * start a new intention. Keys and credentials stay in this page's memory. */
export function useSubmissionKey() {
  const current = useRef<{ payload: string; key: string }>();
  return {
    forPayload(payload: string) {
      if (current.current?.payload !== payload) current.current = { payload, key: crypto.randomUUID() };
      return current.current.key;
    },
    accepted() { current.current = undefined; }
  };
}
