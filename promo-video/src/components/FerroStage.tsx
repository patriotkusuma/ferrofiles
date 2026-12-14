import React from 'react';
import {AbsoluteFill, interpolate, useCurrentFrame} from 'remotion';
import {MOLTEN_STAGE, TOTAL_FRAMES} from '../theme';

export const FerroStage: React.FC<{children: React.ReactNode}> = ({children}) => {
  const frame = useCurrentFrame();

  const orb1X = interpolate(frame, [0, TOTAL_FRAMES], [14, 24]);
  const orb1Y = interpolate(frame, [0, TOTAL_FRAMES], [10, 18]);
  const orb2X = interpolate(frame, [0, TOTAL_FRAMES], [86, 76]);
  const orb2Y = interpolate(frame, [0, TOTAL_FRAMES], [78, 66]);
  const progressPct = interpolate(frame, [0, TOTAL_FRAMES - 1], [0, 100], {
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
  });

  return (
    <AbsoluteFill
      style={{
        background: `linear-gradient(168deg, ${MOLTEN_STAGE.bgTop} 0%, ${MOLTEN_STAGE.bgMid} 48%, ${MOLTEN_STAGE.bgBottom} 100%)`,
        overflow: 'hidden',
        color: MOLTEN_STAGE.textPrimary,
      }}
    >
      {/* Subtle Architectural Grid */}
      <div
        style={{
          position: 'absolute',
          inset: 0,
          backgroundImage:
            'linear-gradient(to right, rgba(255,255,255,0.03) 1px, transparent 1px), linear-gradient(to bottom, rgba(255,255,255,0.03) 1px, transparent 1px)',
          backgroundSize: '108px 108px',
          opacity: 0.75,
        }}
      />

      {/* Ambient Molten Rust Orb (soft radial falloff, zero CSS blur pass) */}
      <div
        style={{
          position: 'absolute',
          left: `${orb1X}%`,
          top: `${orb1Y}%`,
          width: 980,
          height: 980,
          transform: 'translate(-50%, -50%)',
          borderRadius: '50%',
          background:
            'radial-gradient(circle, rgba(255,107,53,0.24) 0%, rgba(255,107,53,0.10) 36%, rgba(255,107,53,0.02) 58%, rgba(255,107,53,0) 74%)',
          pointerEvents: 'none',
        }}
      />

      {/* Ambient Steel Cyan Orb (soft radial falloff, zero CSS blur pass) */}
      <div
        style={{
          position: 'absolute',
          left: `${orb2X}%`,
          top: `${orb2Y}%`,
          width: 1060,
          height: 1060,
          transform: 'translate(-50%, -50%)',
          borderRadius: '50%',
          background:
            'radial-gradient(circle, rgba(56,189,248,0.20) 0%, rgba(56,189,248,0.08) 38%, rgba(56,189,248,0.02) 60%, rgba(56,189,248,0) 74%)',
          pointerEvents: 'none',
        }}
      />

      {/* Center Soft Horizon Glow */}
      <div
        style={{
          position: 'absolute',
          left: '50%',
          top: '52%',
          width: 920,
          height: 920,
          transform: 'translate(-50%, -50%)',
          borderRadius: '50%',
          background:
            'radial-gradient(circle, rgba(255,255,255,0.035) 0%, rgba(255,255,255,0) 70%)',
          pointerEvents: 'none',
        }}
      />

      {children}

      {/* Sleek Bottom Timeline Hairline */}
      <div
        style={{
          position: 'absolute',
          left: 0,
          right: 0,
          bottom: 0,
          height: 5,
          background: 'rgba(255,255,255,0.06)',
        }}
      >
        <div
          style={{
            height: '100%',
            width: `${progressPct}%`,
            background: `linear-gradient(90deg, ${MOLTEN_STAGE.moltenOrange}, ${MOLTEN_STAGE.steelCyan})`,
          }}
        />
      </div>
    </AbsoluteFill>
  );
};
