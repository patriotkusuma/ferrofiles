import React from 'react';
import {useCurrentFrame} from 'remotion';
import {FONT_MONO, FONT_SANS, MOLTEN_STAGE} from '../theme';
import {reveal} from './Motion';

export const SceneCaption: React.FC<{
  kicker: string;
  headline: string;
  subline: string;
  accentColor?: string;
}> = ({
  kicker,
  headline,
  subline,
  accentColor = MOLTEN_STAGE.steelCyan,
}) => {
  const frame = useCurrentFrame();
  const kP = reveal(frame, 2, 16);
  const hP = reveal(frame, 6, 20);
  const sP = reveal(frame, 12, 20);

  return (
    <div
      style={{
        position: 'absolute',
        top: 74,
        left: 64,
        right: 64,
        display: 'flex',
        flexDirection: 'column',
        alignItems: 'center',
        textAlign: 'center',
        zIndex: 30,
      }}
    >
      {/* Kicker Pill */}
      <div
        style={{
          opacity: kP,
          transform: `translateY(${(1 - kP) * 16}px)`,
          padding: '8px 20px',
          borderRadius: 999,
          background: MOLTEN_STAGE.glassBg,
          border: `1px solid ${accentColor}55`,
          fontFamily: FONT_MONO,
          fontSize: 18,
          fontWeight: 600,
          letterSpacing: '0.08em',
          color: accentColor,
          marginBottom: 18,
        }}
      >
        {kicker}
      </div>

      {/* Headline */}
      <div
        style={{
          opacity: hP,
          transform: `translateY(${(1 - hP) * 20}px)`,
          fontFamily: FONT_SANS,
          fontSize: 54,
          fontWeight: 800,
          lineHeight: 1.1,
          letterSpacing: '-0.025em',
          color: MOLTEN_STAGE.textPrimary,
          marginBottom: 14,
        }}
      >
        {headline}
      </div>

      {/* Subline */}
      <div
        style={{
          opacity: sP,
          transform: `translateY(${(1 - sP) * 18}px)`,
          fontFamily: FONT_SANS,
          fontSize: 25,
          fontWeight: 500,
          lineHeight: 1.35,
          color: MOLTEN_STAGE.textSecondary,
          maxWidth: 880,
        }}
      >
        {subline}
      </div>
    </div>
  );
};
