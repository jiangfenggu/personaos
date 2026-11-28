import { useEffect, useState } from 'react';
import { BrainCircuit } from 'lucide-react';
import { LandingCta } from './LandingCta';
import { scrollToLandingSection } from '../scroll';

type Props = {
  onEnterConsole: () => void;
};

const links = [
  { id: 'capabilities', label: '模块' },
  { id: 'how', label: '运转' }
] as const;

export function FluidNav({ onEnterConsole }: Props) {
  const [scrolled, setScrolled] = useState(false);
  const [open, setOpen] = useState(false);

  useEffect(() => {
    let frame = 0;
    const onScroll = () => {
      cancelAnimationFrame(frame);
      frame = requestAnimationFrame(() => setScrolled(window.scrollY > 24));
    };
    onScroll();
    window.addEventListener('scroll', onScroll, { passive: true });
    return () => {
      cancelAnimationFrame(frame);
      window.removeEventListener('scroll', onScroll);
    };
  }, []);

  useEffect(() => {
    document.body.style.overflow = open ? 'hidden' : '';
    return () => {
      document.body.style.overflow = '';
    };
  }, [open]);

  return (
    <>
      <nav className={scrolled ? 'fluid-nav is-scrolled' : 'fluid-nav'} aria-label="落地页导航">
        <button
          type="button"
          className="fluid-nav-brand"
          onClick={() => window.scrollTo({ top: 0, behavior: 'smooth' })}
        >
          <span className="fluid-nav-mark" aria-hidden>
            <BrainCircuit size={16} strokeWidth={1.5} color="#fff" />
          </span>
          <strong>PersonaOS</strong>
        </button>

        <div className="fluid-nav-links">
          {links.map((link) => (
            <button
              key={link.id}
              type="button"
              className="fluid-nav-link"
              onClick={() => scrollToLandingSection(link.id)}
            >
              {link.label}
            </button>
          ))}
        </div>

        <LandingCta onClick={onEnterConsole}>打开控制台</LandingCta>

        <button
          type="button"
          className={open ? 'fluid-nav-menu-btn is-open' : 'fluid-nav-menu-btn'}
          aria-label={open ? '关闭菜单' : '打开菜单'}
          aria-expanded={open}
          onClick={() => setOpen((v) => !v)}
        >
          <span />
        </button>
      </nav>

      {open && (
        <div className="fluid-nav-overlay" role="dialog" aria-modal="true" aria-label="移动导航">
          {links.map((link, index) => (
            <button
              key={link.id}
              type="button"
              style={{ animationDelay: `${80 + index * 60}ms` }}
              onClick={() => {
                setOpen(false);
                scrollToLandingSection(link.id);
              }}
            >
              {link.label}
            </button>
          ))}
          <button
            type="button"
            className="nav-overlay-cta"
            style={{ animationDelay: '200ms' }}
            onClick={() => {
              setOpen(false);
              onEnterConsole();
            }}
          >
            打开控制台
          </button>
        </div>
      )}
    </>
  );
}
