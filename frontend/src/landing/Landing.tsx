import './landing.css';
import { FluidNav } from './components/FluidNav';
import { Hero } from './components/Hero';
import { CapabilityBento } from './components/CapabilityBento';
import { HowItWorks } from './components/HowItWorks';
import { TrustStrip } from './components/TrustStrip';
import { FooterCta } from './components/FooterCta';

type Props = {
  onEnterConsole: () => void;
};

export default function Landing({ onEnterConsole }: Props) {
  return (
    <div className="landing-root">
      <div className="landing-atmosphere" aria-hidden>
        <span className="atm-base" />
        <span className="atm-ceiling" />
        <span className="atm-horizon" />
        <span className="atm-vignette" />
        <span className="atm-grain" />
      </div>
      <FluidNav onEnterConsole={onEnterConsole} />
      <main>
        <Hero onEnterConsole={onEnterConsole} />
        <CapabilityBento />
        <HowItWorks />
        <TrustStrip />
      </main>
      <FooterCta onEnterConsole={onEnterConsole} />
    </div>
  );
}
