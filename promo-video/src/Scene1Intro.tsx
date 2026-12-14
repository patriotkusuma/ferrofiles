import React from 'react';
import {
  Img,
  interpolate,
  staticFile,
  useCurrentFrame,
  useVideoConfig,
} from 'remotion';
import {FONT_MONO, FONT_SANS, MOLTEN_STAGE} from './theme';
import {EASE_OUT, reveal, SceneEnvelope} from './components/Motion';

const METRICS = [
  {label: '<50ms FTS5', color: MOLTEN_STAGE.steelCyan},
  {label: 'Zero Lag', color: MOLTEN_STAGE.moltenOrange},
  {label: 'Offline-First', color: MOLTEN_STAGE.emerald},
];

export const Scene1Intro: React.FC = () => {
  const frame = useCurrentFrame();
  const {durationInFrames} = useVideoConfig();

  const badgeP = reveal(frame, 4, 20);
  const iconP = reveal(frame, 10, 26);
  const headlineP = reveal(frame, 22, 26);
  const sublineP = reveal(frame, 46, 24);
  const footerP = reveal(frame, 100, 24);

  const iconFloat = Math.sin(frame * 0.05) * 6;
  const ringRotate = interpolate(frame, [0, durationInFrames], [0, 48]);

  return (
    <SceneEnvelope
      durationInFrames={durationInFrames}
      disableFadeIn
      fadeOutFrames={16}
    >
      <div
        style={{
          position: 'absolute',
          inset: 0,
          padding: '120px 72px',
          display: 'flex',
          flexDirection: 'column',
          alignItems: 'center',
          justifyContent: 'center',
          textAlign: 'center',
        }}
      >
        {/* Top Tag Pill */}
        <div
          style={{
            opacity: badgeP,
            transform: `translateY(${(1 - badgeP) * 20}px)`,
            padding: '11px 26px',
            borderRadius: 999,
            background: MOLTEN_STAGE.glassBg,
            border: '1px solid rgba(56, 189, 248, 0.40)',
            fontFamily: FONT_MONO,
            fontSize: 19,
            fontWeight: 600,
            letterSpacing: '0.10em',
            color: MOLTEN_STAGE.steelCyan,
            marginBottom: 56,
          }}
        >
          RUST-POWERED ANDROID FILE MANAGER
        </div>

        {/* VectorCraft Icon Badge Reveal */}
        <div
          style={{
            position: 'relative',
            width: 300,
            height: 300,
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            marginBottom: 58,
            opacity: iconP,
            transform: `scale(${0.86 + iconP * 0.14}) translateY(${iconFloat}px)`,
          }}
        >
          {/* Ambient halo behind icon */}
          <div
            style={{
              position: 'absolute',
              inset: -28,
              borderRadius: '50%',
              background:
                'radial-gradient(circle, rgba(255,107,53,0.30) 0%, rgba(56,189,248,0.14) 44%, transparent 72%)',
            }}
          />

          {/* Orbiting precision ring */}
          <div
            style={{
              position: 'absolute',
              inset: -8,
              borderRadius: 78,
              border: '1.5px dashed rgba(255, 255, 255, 0.20)',
              transform: `rotate(${ringRotate * 0.35}deg)`,
            }}
          />

          {/* Frosted Glass Icon Container */}
          <div
            style={{
              width: 268,
              height: 268,
              borderRadius: 64,
              padding: 16,
              background: 'rgba(255,255,255,0.08)',
              border: '1.5px solid rgba(255,255,255,0.22)',
              boxShadow:
                '0 30px 72px rgba(0,0,0,0.58), 0 0 42px rgba(255,107,53,0.22)',
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'center',
              position: 'relative',
            }}
          >
            <Img
              src={staticFile('ferrofiles-icon-1024.png')}
              style={{
                width: '100%',
                height: '100%',
                borderRadius: 48,
                display: 'block',
              }}
            />
          </div>
        </div>

        {/* Bold Headline */}
        <div
          style={{
            opacity: headlineP,
            transform: `translateY(${(1 - headlineP) * 28}px)`,
            fontFamily: FONT_SANS,
            fontSize: 74,
            fontWeight: 800,
            lineHeight: 1.08,
            letterSpacing: '-0.03em',
            color: MOLTEN_STAGE.textPrimary,
            marginBottom: 28,
            maxWidth: 920,
          }}
        >
          File Explorer Android
          <br />
          <span
            style={{
              background: `linear-gradient(90deg, ${MOLTEN_STAGE.moltenOrange} 0%, #FF9E6D 55%, ${MOLTEN_STAGE.steelCyan} 100%)`,
              WebkitBackgroundClip: 'text',
              WebkitTextFillColor: 'transparent',
            }}
          >
            Super Cepat
          </span>
        </div>

        {/* Subline */}
        <div
          style={{
            opacity: sublineP,
            transform: `translateY(${(1 - sublineP) * 22}px)`,
            fontFamily: FONT_SANS,
            fontSize: 33,
            fontWeight: 500,
            lineHeight: 1.4,
            color: MOLTEN_STAGE.textSecondary,
            marginBottom: 56,
            maxWidth: 860,
          }}
        >
          Rust Core Engine • 100k+ Files in &lt;5s
        </div>

        {/* Clean Speed Metric Pills */}
        <div
          style={{
            display: 'flex',
            flexWrap: 'wrap',
            justifyContent: 'center',
            gap: 18,
            marginBottom: 70,
          }}
        >
          {METRICS.map((metric, idx) => {
            const p = reveal(frame, 68 + idx * 12, 20, EASE_OUT);
            const focusWave = Math.max(
              0,
              Math.sin((frame - (115 + idx * 24)) * 0.08)
            );
            return (
              <div
                key={metric.label}
                style={{
                  opacity: p,
                  transform: `translateY(${(1 - p) * 22}px) scale(${
                    0.94 + p * 0.06 + focusWave * 0.02
                  })`,
                  padding: '16px 28px',
                  borderRadius: 22,
                  background: MOLTEN_STAGE.glassBgStrong,
                  border: `1px solid ${
                    focusWave > 0.5 ? metric.color : MOLTEN_STAGE.glassBorder
                  }`,
                  boxShadow: '0 14px 34px rgba(0,0,0,0.32)',
                  display: 'flex',
                  alignItems: 'center',
                  gap: 12,
                }}
              >
                <span
                  style={{
                    width: 11,
                    height: 11,
                    borderRadius: '50%',
                    background: metric.color,
                    boxShadow: `0 0 12px ${metric.color}`,
                  }}
                />
                <span
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 23,
                    fontWeight: 700,
                    color: MOLTEN_STAGE.textPrimary,
                  }}
                >
                  {metric.label}
                </span>
              </div>
            );
          })}
        </div>

        {/* Bottom Subtle Release Badge */}
        <div
          style={{
            opacity: footerP,
            transform: `translateY(${(1 - footerP) * 14}px)`,
            fontFamily: FONT_MONO,
            fontSize: 19,
            fontWeight: 500,
            color: MOLTEN_STAGE.textMuted,
            letterSpacing: '0.06em',
          }}
        >
          v0.1.0 • NATIVE ARM64 JNI ENGINE
        </div>
      </div>
    </SceneEnvelope>
  );
};
