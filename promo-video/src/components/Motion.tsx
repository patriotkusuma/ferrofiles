import React from 'react';
import {Easing, interpolate, useCurrentFrame} from 'remotion';

export const EASE_OUT = Easing.bezier(0.22, 1, 0.36, 1);
export const EASE_IN_OUT = Easing.bezier(0.45, 0, 0.55, 1);

export const clamp01 = (v: number): number => Math.max(0, Math.min(1, v));

export const reveal = (
  frame: number,
  start: number,
  duration = 20,
  easing = EASE_OUT
): number => {
  return interpolate(frame, [start, start + duration], [0, 1], {
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
    easing,
  });
};

export const SceneEnvelope: React.FC<{
  durationInFrames: number;
  fadeInFrames?: number;
  fadeOutFrames?: number;
  disableFadeIn?: boolean;
  disableFadeOut?: boolean;
  children: React.ReactNode;
}> = ({
  durationInFrames,
  fadeInFrames = 14,
  fadeOutFrames = 14,
  disableFadeIn = false,
  disableFadeOut = false,
  children,
}) => {
  const frame = useCurrentFrame();

  const enter = disableFadeIn
    ? 1
    : interpolate(frame, [0, fadeInFrames], [0, 1], {
        extrapolateLeft: 'clamp',
        extrapolateRight: 'clamp',
        easing: EASE_OUT,
      });

  const exit = disableFadeOut
    ? 1
    : interpolate(
        frame,
        [durationInFrames - fadeOutFrames, durationInFrames],
        [1, 0],
        {
          extrapolateLeft: 'clamp',
          extrapolateRight: 'clamp',
          easing: EASE_IN_OUT,
        }
      );

  const opacity = enter * exit;
  const scale = disableFadeIn
    ? 1 - (1 - exit) * 0.012
    : 0.985 + enter * 0.015 - (1 - exit) * 0.01;

  return (
    <div
      style={{
        position: 'absolute',
        inset: 0,
        opacity,
        transform: `scale(${scale})`,
        transformOrigin: 'center center',
      }}
    >
      {children}
    </div>
  );
};

export const FadeUp: React.FC<{
  start: number;
  duration?: number;
  distance?: number;
  style?: React.CSSProperties;
  children: React.ReactNode;
}> = ({start, duration = 20, distance = 28, style, children}) => {
  const frame = useCurrentFrame();
  const p = reveal(frame, start, duration);
  return (
    <div
      style={{
        opacity: p,
        transform: `translateY(${(1 - p) * distance}px)`,
        ...style,
      }}
    >
      {children}
    </div>
  );
};

const parseHex = (hex: string): [number, number, number] => {
  const clean = hex.replace('#', '');
  const full =
    clean.length === 3
      ? clean
          .split('')
          .map((c) => c + c)
          .join('')
      : clean;
  const num = parseInt(full, 16);
  return [(num >> 16) & 255, (num >> 8) & 255, num & 255];
};

export const mixHex = (hexA: string, hexB: string, t: number): string => {
  const f = clamp01(t);
  const [r1, g1, b1] = parseHex(hexA);
  const [r2, g2, b2] = parseHex(hexB);
  const r = Math.round(r1 + (r2 - r1) * f);
  const g = Math.round(g1 + (g2 - g1) * f);
  const b = Math.round(b1 + (b2 - b1) * f);
  return `rgb(${r}, ${g}, ${b})`;
};

export const hexAlpha = (hex: string, alpha: number): string => {
  const [r, g, b] = parseHex(hex);
  return `rgba(${r}, ${g}, ${b}, ${clamp01(alpha)})`;
};
