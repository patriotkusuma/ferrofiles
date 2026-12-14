import React from 'react';
import {Img, staticFile, useCurrentFrame, useVideoConfig} from 'remotion';
import {FONT_MONO, FONT_SANS, MOLTEN_STAGE} from './theme';
import {GithubIcon} from './components/Icons';
import {EASE_OUT, reveal, SceneEnvelope} from './components/Motion';

const HIGHLIGHTS = [
  'Rust Core + FTS5',
  'Compress & Convert',
  'FerroDrop QR • iOS/PC',
  '4 Live Themes',
];

export const Scene5Outro: React.FC = () => {
  const frame = useCurrentFrame();
  const {durationInFrames} = useVideoConfig();

  // All elements settle cleanly before local frame 45
  const logoP = reveal(frame, 2, 18, EASE_OUT);
  const taglineP = reveal(frame, 10, 18, EASE_OUT);
  const chipsP = reveal(frame, 16, 18, EASE_OUT);
  const repoP = reveal(frame, 22, 18, EASE_OUT);
  const footerP = reveal(frame, 26, 16, EASE_OUT);

  const floatY = Math.sin(frame * 0.055) * 4;

  return (
    <SceneEnvelope
      durationInFrames={durationInFrames}
      fadeInFrames={14}
      disableFadeOut
    >
      <div
        style={{
          position: 'absolute',
          inset: 0,
          padding: '120px 68px',
          display: 'flex',
          flexDirection: 'column',
          alignItems: 'center',
          justifyContent: 'center',
          textAlign: 'center',
        }}
      >
        {/* Ambient Signature Halo */}
        <div
          style={{
            position: 'absolute',
            width: 820,
            height: 820,
            borderRadius: '50%',
            background:
              'radial-gradient(circle, rgba(255,107,53,0.16) 0%, rgba(56,189,248,0.10) 44%, transparent 72%)',
            pointerEvents: 'none',
          }}
        />

        {/* Horizontal Logo inside Frosted Pearl Pill (preserves crisp #0F172A "Ferro" contrast) */}
        <div
          style={{
            opacity: logoP,
            transform: `translateY(${(1 - logoP) * 30 + floatY}px) scale(${0.92 + logoP * 0.08})`,
            width: 820,
            padding: '18px 26px',
            borderRadius: 34,
            background: 'linear-gradient(145deg, #FFFFFF 0%, #F1F5F9 100%)',
            border: '2px solid rgba(255, 255, 255, 0.90)',
            boxShadow:
              '0 32px 92px rgba(0,0,0,0.62), 0 0 60px rgba(255,107,53,0.24)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            marginBottom: 60,
            position: 'relative',
          }}
        >
          <Img
            src={staticFile('ferrofiles-logo.png')}
            style={{
              width: '100%',
              height: 'auto',
              display: 'block',
            }}
          />
        </div>

        {/* Crisp Tagline */}
        <div
          style={{
            opacity: taglineP,
            transform: `translateY(${(1 - taglineP) * 24}px)`,
            fontFamily: FONT_SANS,
            fontSize: 40,
            fontWeight: 700,
            lineHeight: 1.35,
            letterSpacing: '-0.015em',
            color: MOLTEN_STAGE.textPrimary,
            marginBottom: 42,
            maxWidth: 900,
          }}
        >
          Explorer • Gallery • Tools • FerroDrop
        </div>

        {/* Feature Spec Chips */}
        <div
          style={{
            opacity: chipsP,
            transform: `translateY(${(1 - chipsP) * 20}px)`,
            display: 'flex',
            flexWrap: 'wrap',
            justifyContent: 'center',
            gap: 16,
            maxWidth: 760,
            marginBottom: 58,
          }}
        >
          {HIGHLIGHTS.map((item) => (
            <div
              key={item}
              style={{
                padding: '13px 24px',
                borderRadius: 999,
                background: MOLTEN_STAGE.glassBg,
                border: `1px solid ${MOLTEN_STAGE.glassBorder}`,
                fontFamily: FONT_MONO,
                fontSize: 20,
                fontWeight: 600,
                color: MOLTEN_STAGE.textSecondary,
              }}
            >
              {item}
            </div>
          ))}
        </div>

        {/* GitHub CTA Glass Pill */}
        <div
          style={{
            opacity: repoP,
            transform: `translateY(${(1 - repoP) * 22}px)`,
            padding: '22px 38px',
            borderRadius: 26,
            background:
              'linear-gradient(135deg, rgba(255,255,255,0.12) 0%, rgba(56,189,248,0.14) 100%)',
            border: '1.5px solid rgba(56, 189, 248, 0.55)',
            boxShadow: '0 20px 54px rgba(0,0,0,0.45)',
            display: 'flex',
            alignItems: 'center',
            gap: 18,
            marginBottom: 40,
          }}
        >
          <GithubIcon size={34} color={MOLTEN_STAGE.textPrimary} />
          <span
            style={{
              fontFamily: FONT_MONO,
              fontSize: 29,
              fontWeight: 700,
              color: MOLTEN_STAGE.steelCyan,
              letterSpacing: '-0.01em',
            }}
          >
            github.com/patriotkusuma/ferrofiles
          </span>
        </div>

        {/* Release Footer */}
        <div
          style={{
            opacity: footerP,
            transform: `translateY(${(1 - footerP) * 14}px)`,
            fontFamily: FONT_MONO,
            fontSize: 19,
            fontWeight: 600,
            color: MOLTEN_STAGE.textMuted,
            letterSpacing: '0.07em',
          }}
        >
          RELEASE v0.2 • OPEN SOURCE ANDROID
        </div>
      </div>
    </SceneEnvelope>
  );
};
