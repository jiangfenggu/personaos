import { ArrowUpRight } from 'lucide-react';
import { useMagnetic } from '../hooks/useMagnetic';

type Props = {
  children: string;
  onClick?: () => void;
  href?: string;
  variant?: 'primary' | 'ghost';
  className?: string;
};

export function LandingCta({ children, onClick, href, variant = 'primary', className = '' }: Props) {
  const { ref, offset, onPointerMove, onPointerLeave } = useMagnetic();
  const classes = ['l-btn', variant === 'ghost' ? 'l-btn-ghost' : '', className].filter(Boolean).join(' ');
  const style = {
    ['--btn-x' as string]: `${offset.x}px`,
    ['--btn-y' as string]: `${offset.y}px`
  };

  const inner = (
    <>
      <span>{children}</span>
      <span className="l-btn-icon" aria-hidden>
        <ArrowUpRight size={16} strokeWidth={1.5} />
      </span>
    </>
  );

  if (href) {
    return (
      <a className={classes} href={href} style={style} onClick={onClick}>
        {inner}
      </a>
    );
  }

  return (
    <button
      type="button"
      ref={ref}
      className={classes}
      style={style}
      onClick={onClick}
      onPointerMove={onPointerMove}
      onPointerLeave={onPointerLeave}
    >
      {inner}
    </button>
  );
}
