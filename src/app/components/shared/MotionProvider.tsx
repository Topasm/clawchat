import type { ReactNode } from 'react';
import { LazyMotion, MotionConfig } from 'framer-motion';

const loadMotionFeatures = () => import('./motionFeatures').then((module) => module.default);

/**
 * Animated components use the lightweight `m` elements; the animation features
 * arrive in their own chunk after first paint instead of with the app shell.
 * Whoever asked their system for less motion gets fades only.
 */
export default function MotionProvider({ children }: { children: ReactNode }) {
  return (
    <LazyMotion features={loadMotionFeatures}>
      <MotionConfig reducedMotion="user">{children}</MotionConfig>
    </LazyMotion>
  );
}
