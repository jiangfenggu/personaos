import { useCallback, useEffect, useRef, useState, type PointerEvent as ReactPointerEvent } from 'react';

const MAX = 8;

export function useMagnetic() {
  const ref = useRef<HTMLButtonElement | null>(null);
  const [offset, setOffset] = useState({ x: 0, y: 0 });
  const enabledRef = useRef(false);
  const frame = useRef(0);

  useEffect(() => {
    if (typeof window === 'undefined') return;
    const fine = window.matchMedia('(pointer: fine)');
    const motion = window.matchMedia('(prefers-reduced-motion: reduce)');
    const sync = () => {
      enabledRef.current = fine.matches && !motion.matches;
      if (!enabledRef.current) setOffset({ x: 0, y: 0 });
    };
    sync();
    fine.addEventListener('change', sync);
    motion.addEventListener('change', sync);
    return () => {
      fine.removeEventListener('change', sync);
      motion.removeEventListener('change', sync);
      cancelAnimationFrame(frame.current);
    };
  }, []);

  const onPointerMove = useCallback((event: ReactPointerEvent<HTMLButtonElement>) => {
    if (!enabledRef.current || !ref.current) return;
    const el = ref.current;
    cancelAnimationFrame(frame.current);
    frame.current = requestAnimationFrame(() => {
      const rect = el.getBoundingClientRect();
      const x = ((event.clientX - rect.left) / rect.width - 0.5) * 2 * MAX;
      const y = ((event.clientY - rect.top) / rect.height - 0.5) * 2 * MAX;
      setOffset({ x, y });
    });
  }, []);

  const onPointerLeave = useCallback(() => {
    cancelAnimationFrame(frame.current);
    setOffset({ x: 0, y: 0 });
  }, []);

  return { ref, offset, onPointerMove, onPointerLeave };
}
