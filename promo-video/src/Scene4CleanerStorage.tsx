import React from 'react';
import {interpolate, useCurrentFrame, useVideoConfig} from 'remotion';
import {APP_THEMES, FONT_MONO, FONT_SANS, MOLTEN_STAGE} from './theme';
import {
  ArchiveZipIcon,
  CompressIcon,
  ConvertIcon,
  ShieldCheckIcon,
} from './components/Icons';
import {EASE_IN_OUT, EASE_OUT, reveal, SceneEnvelope} from './components/Motion';
import {PhoneFrame, PhoneSurfaceStyle} from './components/PhoneShell';

const MOLTEN_SURFACE: PhoneSurfaceStyle = {
  isDark: true,
  bgGradient: APP_THEMES.molten.bgGradient,
  cardBg: APP_THEMES.molten.cardBg,
  cardBorder: APP_THEMES.molten.cardBorder,
  floatingBarBg: APP_THEMES.molten.floatingBarBg,
  floatingBarBorder: APP_THEMES.molten.floatingBarBorder,
  primary: APP_THEMES.molten.primary,
  secondary: APP_THEMES.molten.secondary,
  textPrimary: APP_THEMES.molten.textPrimary,
  textSecondary: APP_THEMES.molten.textSecondary,
  glowTop: APP_THEMES.molten.glowTop,
  glowBottom: APP_THEMES.molten.glowBottom,
};

const ARCHIVE_ENGINES = ['ZIP', '7Z', 'RAR', 'Split 100MB'];

const LARGE_FILES = [
  {
    name: 'RAW_Drone_Master_4K.mov',
    path: 'DCIM/Drone/Projects',
    size: '740 MB',
  },
  {
    name: 'archive_dump_2026.7z',
    path: 'Archives/Backups',
    size: '480 MB',
  },
];

export const Scene4CleanerStorage: React.FC = () => {
  const frame = useCurrentFrame();
  const {durationInFrames} = useVideoConfig();
  const phoneEnter = reveal(frame, 2, 18, EASE_OUT);

  // Proportional timing aligned with VO_4 (260 frames, VO starts local 12):
  // 0.00..0.46 Phase A: Cleaner (BLAKE3 Duplicates + Large Files >50 MB) & Archive Engine
  // 0.46..1.00 Phase B: Batch 7 & 8 Smart Tools (Compress Foto + Convert File offline)
  const sweepStart = Math.round(durationInFrames * 0.39);
  const sweepEnd = Math.round(durationInFrames * 0.47);
  const sweepP = interpolate(frame, [sweepStart, sweepEnd], [0, 1], {
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
    easing: EASE_IN_OUT,
  });

  const phaseAVisible = 1 - sweepP;
  const phaseBVisible = sweepP;
  const cleanerX = -sweepP * 760;
  const toolsX = (1 - sweepP) * 760;

  // Compress estimator bar animation inside Phase B
  const compressBarP = interpolate(
    frame,
    [sweepStart + 4, Math.round(durationInFrames * 0.63)],
    [0, 1],
    {
      extrapolateLeft: 'clamp',
      extrapolateRight: 'clamp',
      easing: EASE_OUT,
    }
  );
  const compressedWidthPct = Math.round(100 - compressBarP * 83); // 100% -> 17% (-83%)

  // Focus pulse shifts cleanly from Compress Foto (0.47..0.66) to Convert File (0.64..0.95)
  const convertFocus = interpolate(
    frame,
    [Math.round(durationInFrames * 0.60), Math.round(durationInFrames * 0.68)],
    [0, 1],
    {
      extrapolateLeft: 'clamp',
      extrapolateRight: 'clamp',
      easing: EASE_IN_OUT,
    }
  );

  return (
    <SceneEnvelope
      durationInFrames={durationInFrames}
      fadeInFrames={14}
      fadeOutFrames={14}
    >
      {/* Editorial Top Caption adapting cleanly across Phase A -> Phase B */}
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
        <div
          style={{
            padding: '8px 20px',
            borderRadius: 999,
            background: MOLTEN_STAGE.glassBg,
            border: `1px solid ${MOLTEN_STAGE.moltenOrange}55`,
            fontFamily: FONT_MONO,
            fontSize: 18,
            fontWeight: 600,
            letterSpacing: '0.08em',
            color: MOLTEN_STAGE.moltenOrangeSoft,
            marginBottom: 18,
          }}
        >
          03 • CLEANER, ARCHIVE &amp; TOOLS
        </div>

        <div style={{position: 'relative', width: '100%', height: 120}}>
          {/* Phase A Headline */}
          <div
            style={{
              position: 'absolute',
              inset: 0,
              opacity: phaseAVisible,
              transform: `translateY(${(1 - phaseAVisible) * -14}px)`,
              display: 'flex',
              flexDirection: 'column',
              alignItems: 'center',
            }}
          >
            <div
              style={{
                fontFamily: FONT_SANS,
                fontSize: 52,
                fontWeight: 800,
                lineHeight: 1.1,
                letterSpacing: '-0.025em',
                color: MOLTEN_STAGE.textPrimary,
                marginBottom: 12,
              }}
            >
              Bersih &amp; Full Archive
            </div>
            <div
              style={{
                fontFamily: FONT_SANS,
                fontSize: 25,
                fontWeight: 500,
                color: MOLTEN_STAGE.textSecondary,
              }}
            >
              BLAKE3 Duplicates &amp; Large Files • ZIP / 7Z / RAR
            </div>
          </div>

          {/* Phase B Headline */}
          <div
            style={{
              position: 'absolute',
              inset: 0,
              opacity: phaseBVisible,
              transform: `translateY(${(1 - phaseBVisible) * 14}px)`,
              display: 'flex',
              flexDirection: 'column',
              alignItems: 'center',
            }}
          >
            <div
              style={{
                fontFamily: FONT_SANS,
                fontSize: 52,
                fontWeight: 800,
                lineHeight: 1.1,
                letterSpacing: '-0.025em',
                color: MOLTEN_STAGE.textPrimary,
                marginBottom: 12,
              }}
            >
              Compress &amp; Convert Offline
            </div>
            <div
              style={{
                fontFamily: FONT_SANS,
                fontSize: 25,
                fontWeight: 500,
                color: MOLTEN_STAGE.textSecondary,
              }}
            >
              Preset WA WebP • Images ↔ PDF • Media3 Video &amp; M4A
            </div>
          </div>
        </div>
      </div>

      {/* Floating Phone Frame */}
      <div
        style={{
          position: 'absolute',
          top: 344,
          left: '50%',
          transform: `translateX(-50%) translateY(${(1 - phoneEnter) * 44}px)`,
          opacity: phoneEnter,
        }}
      >
        <PhoneFrame surface={MOLTEN_SURFACE} activeNav="cleaner">
          {/* PHASE A: Cleaner (BLAKE3 Duplicates + Large Files >50 MB) & Full Archive */}
          <div
            style={{
              position: 'absolute',
              inset: 0,
              padding: '6px 20px 116px',
              transform: `translateX(${cleanerX}px)`,
              opacity: phaseAVisible,
              display: 'flex',
              flexDirection: 'column',
              justifyContent: 'space-between',
            }}
          >
            {/* Header */}
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                padding: '0 2px',
              }}
            >
              <span style={{fontSize: 23, fontWeight: 800}}>
                Storage Cleaner
              </span>
              <span
                style={{
                  fontFamily: FONT_MONO,
                  fontSize: 13,
                  fontWeight: 700,
                  padding: '5px 12px',
                  borderRadius: 999,
                  background: 'rgba(255, 107, 53, 0.18)',
                  border: `1px solid ${MOLTEN_STAGE.moltenOrange}`,
                  color: MOLTEN_STAGE.moltenOrange,
                }}
              >
                BLAKE3 Rust
              </span>
            </div>

            {/* Sub-tabs */}
            <div style={{display: 'flex', gap: 8}}>
              {[
                {label: 'Large >50 MB', active: false},
                {label: 'BLAKE3 Duplicates', active: true},
                {label: 'Junk & Empty', active: false},
              ].map((tab) => (
                <div
                  key={tab.label}
                  style={{
                    padding: '8px 14px',
                    borderRadius: 999,
                    background: tab.active
                      ? MOLTEN_STAGE.moltenOrange
                      : MOLTEN_SURFACE.cardBg,
                    border: `1px solid ${
                      tab.active
                        ? MOLTEN_STAGE.moltenOrange
                        : MOLTEN_SURFACE.cardBorder
                    }`,
                    fontSize: 14,
                    fontWeight: 700,
                    color: tab.active ? '#FFFFFF' : '#CBD5E1',
                    whiteSpace: 'nowrap',
                  }}
                >
                  {tab.label}
                </div>
              ))}
            </div>

            {/* Save 1.8 GB Highlight Card */}
            <div
              style={{
                padding: '17px 20px',
                borderRadius: 22,
                background:
                  'linear-gradient(135deg, rgba(16,185,129,0.20) 0%, rgba(56,189,248,0.12) 100%)',
                border: '1.5px solid rgba(16, 185, 129, 0.50)',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 12,
              }}
            >
              <div>
                <div
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 13,
                    fontWeight: 700,
                    color: '#6EE7B7',
                    letterSpacing: '0.06em',
                  }}
                >
                  2-STAGE BLAKE3 VERIFIED
                </div>
                <div style={{fontSize: 21, fontWeight: 800, marginTop: 3}}>
                  34 Exact Duplicates Found
                </div>
              </div>
              <div
                style={{
                  padding: '10px 16px',
                  borderRadius: 16,
                  background: MOLTEN_STAGE.emerald,
                  color: '#022C22',
                  fontFamily: FONT_MONO,
                  fontSize: 17.5,
                  fontWeight: 800,
                  whiteSpace: 'nowrap',
                }}
              >
                Save 1.8 GB
              </div>
            </div>

            {/* Duplicate Group with Full Paths */}
            <div
              style={{
                padding: '16px 17px',
                borderRadius: 20,
                background: MOLTEN_SURFACE.cardBg,
                border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
                display: 'flex',
                flexDirection: 'column',
                gap: 10,
              }}
            >
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                }}
              >
                <span style={{fontSize: 18, fontWeight: 700}}>
                  video_master_4k.mp4
                </span>
                <span
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 14.5,
                    fontWeight: 700,
                    color: MOLTEN_STAGE.moltenOrange,
                  }}
                >
                  612 MB × 2
                </span>
              </div>

              <div
                style={{
                  padding: '9px 12px',
                  borderRadius: 12,
                  background: 'rgba(16, 185, 129, 0.10)',
                  border: '1px solid rgba(16, 185, 129, 0.25)',
                  fontFamily: FONT_MONO,
                  fontSize: 12.5,
                  color: '#A7F3D0',
                  whiteSpace: 'nowrap',
                  overflow: 'hidden',
                  textOverflow: 'ellipsis',
                }}
              >
                KEEP: /storage/emulated/0/DCIM/Camera/video_master_4k.mp4
              </div>

              <div
                style={{
                  padding: '9px 12px',
                  borderRadius: 12,
                  background: 'rgba(248, 113, 113, 0.12)',
                  border: '1px solid rgba(248, 113, 113, 0.30)',
                  fontFamily: FONT_MONO,
                  fontSize: 12.5,
                  color: '#FECACA',
                  whiteSpace: 'nowrap',
                  overflow: 'hidden',
                  textOverflow: 'ellipsis',
                }}
              >
                DEL : /storage/emulated/0/WhatsApp/Media/Sent/video_master_4k.mp4
              </div>
            </div>

            {/* Large Files (>50 MB) Card */}
            <div
              style={{
                padding: '15px 17px',
                borderRadius: 20,
                background: MOLTEN_SURFACE.cardBg,
                border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
                display: 'flex',
                flexDirection: 'column',
                gap: 10,
              }}
            >
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                }}
              >
                <span style={{fontSize: 17.5, fontWeight: 800}}>
                  Large Files (&gt;50 MB)
                </span>
                <span
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 12.5,
                    fontWeight: 700,
                    padding: '4px 10px',
                    borderRadius: 999,
                    background: 'rgba(56, 189, 248, 0.16)',
                    border: '1px solid rgba(56, 189, 248, 0.38)',
                    color: MOLTEN_STAGE.steelCyan,
                  }}
                >
                  4.2 GB Indexed
                </span>
              </div>

              {LARGE_FILES.map((file) => (
                <div
                  key={file.name}
                  style={{
                    padding: '10px 12px',
                    borderRadius: 14,
                    background: 'rgba(255,255,255,0.05)',
                    border: '1px solid rgba(255,255,255,0.10)',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    gap: 10,
                  }}
                >
                  <div style={{minWidth: 0}}>
                    <div
                      style={{
                        fontSize: 15.5,
                        fontWeight: 700,
                        color: '#F8FAFC',
                        whiteSpace: 'nowrap',
                        overflow: 'hidden',
                        textOverflow: 'ellipsis',
                      }}
                    >
                      {file.name}
                    </div>
                    <div
                      style={{
                        fontFamily: FONT_MONO,
                        fontSize: 12,
                        color: MOLTEN_STAGE.textMuted,
                        marginTop: 2,
                      }}
                    >
                      {file.path}
                    </div>
                  </div>
                  <span
                    style={{
                      fontFamily: FONT_MONO,
                      fontSize: 14,
                      fontWeight: 800,
                      color: MOLTEN_STAGE.moltenOrangeSoft,
                      whiteSpace: 'nowrap',
                    }}
                  >
                    {file.size}
                  </span>
                </div>
              ))}
            </div>

            {/* Full Archive Support Card with explicit ZIP • 7Z • RAR • Split 100MB pills */}
            <div
              style={{
                padding: '16px 18px',
                borderRadius: 22,
                background: 'rgba(255, 179, 0, 0.12)',
                border: '1.5px solid rgba(255, 179, 0, 0.48)',
                display: 'flex',
                flexDirection: 'column',
                gap: 12,
              }}
            >
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  gap: 12,
                }}
              >
                <div style={{display: 'flex', alignItems: 'center', gap: 12}}>
                  <div
                    style={{
                      width: 44,
                      height: 44,
                      borderRadius: 14,
                      background: 'rgba(255, 179, 0, 0.22)',
                      display: 'flex',
                      alignItems: 'center',
                      justifyContent: 'center',
                    }}
                  >
                    <ArchiveZipIcon size={23} color={MOLTEN_STAGE.amber} />
                  </div>
                  <div>
                    <div
                      style={{
                        fontSize: 18.5,
                        fontWeight: 800,
                        color: '#FEF3C7',
                      }}
                    >
                      Full Archive Engine
                    </div>
                    <div
                      style={{fontSize: 13.5, color: '#FDE68A', marginTop: 2}}
                    >
                      Smart Extract • Compress • Multi-Part
                    </div>
                  </div>
                </div>
                <span
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 12,
                    fontWeight: 800,
                    padding: '5px 10px',
                    borderRadius: 999,
                    background: 'rgba(255, 179, 0, 0.24)',
                    color: '#FDE68A',
                  }}
                >
                  NATIVE
                </span>
              </div>

              <div style={{display: 'flex', flexWrap: 'wrap', gap: 8}}>
                {ARCHIVE_ENGINES.map((pill) => (
                  <div
                    key={pill}
                    style={{
                      padding: '7px 14px',
                      borderRadius: 12,
                      background: MOLTEN_STAGE.amber,
                      color: '#1F1600',
                      fontFamily: FONT_MONO,
                      fontSize: 13.5,
                      fontWeight: 800,
                      whiteSpace: 'nowrap',
                    }}
                  >
                    {pill}
                  </div>
                ))}
              </div>
            </div>

            {/* Junk & Empty Folders Sweep Row */}
            <div
              style={{
                padding: '15px 18px',
                borderRadius: 20,
                background: MOLTEN_SURFACE.cardBg,
                border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 12,
              }}
            >
              <div>
                <div style={{fontSize: 17, fontWeight: 700, color: '#F8FAFC'}}>
                  Junk, Temp &amp; Empty Folders
                </div>
                <div
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 13,
                    color: MOLTEN_STAGE.textMuted,
                    marginTop: 3,
                  }}
                >
                  142 .tmp / .log • 18 empty dirs ready
                </div>
              </div>
              <span
                style={{
                  fontFamily: FONT_MONO,
                  fontSize: 14,
                  fontWeight: 800,
                  padding: '6px 12px',
                  borderRadius: 12,
                  background: 'rgba(56, 189, 248, 0.16)',
                  border: '1px solid rgba(56, 189, 248, 0.40)',
                  color: MOLTEN_STAGE.steelCyan,
                  whiteSpace: 'nowrap',
                }}
              >
                +640 MB
              </span>
            </div>

            {/* Bottom Smart Sweep CTA Strip */}
            <div
              style={{
                padding: '15px 18px',
                borderRadius: 20,
                background:
                  'linear-gradient(135deg, rgba(255,107,53,0.22) 0%, rgba(16,185,129,0.16) 100%)',
                border: '1.5px solid rgba(255, 107, 53, 0.45)',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 12,
              }}
            >
              <div>
                <div
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 11.5,
                    fontWeight: 700,
                    color: '#FED7AA',
                    letterSpacing: '0.06em',
                  }}
                >
                  TOTAL RUANG DAPAT DIHEMAT
                </div>
                <div style={{fontSize: 18, fontWeight: 800, color: '#FFFFFF'}}>
                  2.44 GB Siap Dibersihkan
                </div>
              </div>
              <div
                style={{
                  padding: '9px 16px',
                  borderRadius: 14,
                  background: MOLTEN_STAGE.moltenOrange,
                  color: '#FFFFFF',
                  fontSize: 14,
                  fontWeight: 800,
                  whiteSpace: 'nowrap',
                }}
              >
                Bersihkan →
              </div>
            </div>
          </div>

          {/* PHASE B: Batch 7 & 8 Smart Tools (Compress Foto + Convert File) */}
          <div
            style={{
              position: 'absolute',
              inset: 0,
              padding: '6px 20px 116px',
              transform: `translateX(${toolsX}px)`,
              opacity: phaseBVisible,
              display: 'flex',
              flexDirection: 'column',
              gap: 18,
            }}
          >
            {/* Header */}
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                padding: '0 2px',
              }}
            >
              <span style={{fontSize: 23, fontWeight: 800}}>
                Smart Batch Tools
              </span>
              <span
                style={{
                  fontFamily: FONT_MONO,
                  fontSize: 13,
                  fontWeight: 700,
                  padding: '5px 12px',
                  borderRadius: 999,
                  background: 'rgba(16, 185, 129, 0.16)',
                  border: '1px solid rgba(16, 185, 129, 0.48)',
                  color: '#6EE7B7',
                }}
              >
                100% OFFLINE
              </span>
            </div>

            <div
              style={{
                flex: 1,
                display: 'flex',
                flexDirection: 'column',
                justifyContent: 'flex-start',
                gap: 18,
              }}
            >
              {/* Batch Input Summary Bar */}
              <div
                style={{
                  padding: '13px 16px',
                  borderRadius: 18,
                  background: MOLTEN_SURFACE.cardBg,
                  border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  gap: 10,
                }}
              >
                <div style={{fontSize: 14.5, fontWeight: 700, color: '#E2E8F0'}}>
                  Antrean: 4 Foto RAW • 1 PDF • 1 Video 4K
                </div>
                <span
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 12.5,
                    fontWeight: 700,
                    color: MOLTEN_STAGE.moltenOrangeSoft,
                    whiteSpace: 'nowrap',
                  }}
                >
                  6 Item
                </span>
              </div>

            {/* Floating Card 1: Compress Foto */}
            <div
              style={{
                padding: '22px 20px',
                borderRadius: 26,
                background:
                  'linear-gradient(155deg, rgba(25, 34, 56, 0.96) 0%, rgba(15, 21, 36, 0.96) 100%)',
                border: `1.5px solid ${
                  convertFocus < 0.5
                    ? MOLTEN_STAGE.moltenOrange
                    : 'rgba(255,255,255,0.18)'
                }`,
                boxShadow:
                  convertFocus < 0.5
                    ? '0 20px 48px rgba(0,0,0,0.48), 0 0 28px rgba(255,107,53,0.18)'
                    : '0 16px 36px rgba(0,0,0,0.40)',
                display: 'flex',
                flexDirection: 'column',
                gap: 15,
              }}
            >
              {/* Card Title */}
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  gap: 12,
                }}
              >
                <div style={{display: 'flex', alignItems: 'center', gap: 12}}>
                  <div
                    style={{
                      width: 46,
                      height: 46,
                      borderRadius: 15,
                      background: 'rgba(255, 107, 53, 0.20)',
                      border: '1px solid rgba(255, 107, 53, 0.45)',
                      display: 'flex',
                      alignItems: 'center',
                      justifyContent: 'center',
                    }}
                  >
                    <CompressIcon
                      size={23}
                      color={MOLTEN_STAGE.moltenOrange}
                    />
                  </div>
                  <div>
                    <div style={{fontSize: 21, fontWeight: 800}}>
                      Compress Foto
                    </div>
                    <div
                      style={{
                        fontSize: 13.5,
                        color: MOLTEN_STAGE.textSecondary,
                        marginTop: 1,
                      }}
                    >
                      4 foto dipilih • Batch Compressor
                    </div>
                  </div>
                </div>

                <span
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 12.5,
                    fontWeight: 700,
                    padding: '5px 11px',
                    borderRadius: 999,
                    background: 'rgba(255,255,255,0.09)',
                    color: '#E2E8F0',
                  }}
                >
                  Max 1600px
                </span>
              </div>

              {/* Preset & Format Pills */}
              <div style={{display: 'flex', flexWrap: 'wrap', gap: 9}}>
                <div
                  style={{
                    padding: '8px 14px',
                    borderRadius: 999,
                    background: MOLTEN_STAGE.moltenOrange,
                    color: '#FFFFFF',
                    fontSize: 14,
                    fontWeight: 800,
                    whiteSpace: 'nowrap',
                  }}
                >
                  WA &amp; Sosmed Preset
                </div>
                <div
                  style={{
                    padding: '8px 14px',
                    borderRadius: 999,
                    background: 'rgba(56, 189, 248, 0.18)',
                    border: `1px solid ${MOLTEN_STAGE.steelCyan}`,
                    color: MOLTEN_STAGE.steelCyan,
                    fontFamily: FONT_MONO,
                    fontSize: 14,
                    fontWeight: 800,
                    whiteSpace: 'nowrap',
                  }}
                >
                  WebP 75%
                </div>
                <div
                  style={{
                    padding: '8px 14px',
                    borderRadius: 999,
                    background: 'rgba(255,255,255,0.08)',
                    border: '1px solid rgba(255,255,255,0.14)',
                    color: '#CBD5E1',
                    fontSize: 13.5,
                    fontWeight: 600,
                    whiteSpace: 'nowrap',
                  }}
                >
                  Ultra Hemat
                </div>
              </div>

              {/* Live Estimator Highlight */}
              <div
                style={{
                  padding: '15px 16px',
                  borderRadius: 18,
                  background:
                    'linear-gradient(135deg, rgba(16,185,129,0.18) 0%, rgba(56,189,248,0.10) 100%)',
                  border: '1.5px solid rgba(16, 185, 129, 0.45)',
                  display: 'flex',
                  flexDirection: 'column',
                  gap: 10,
                }}
              >
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                  }}
                >
                  <span
                    style={{
                      fontFamily: FONT_MONO,
                      fontSize: 12,
                      fontWeight: 700,
                      color: '#A7F3D0',
                      letterSpacing: '0.06em',
                    }}
                  >
                    LIVE SIZE ESTIMATOR
                  </span>
                  <span
                    style={{
                      fontFamily: FONT_MONO,
                      fontSize: 12,
                      fontWeight: 700,
                      color: '#6EE7B7',
                    }}
                  >
                    HEMAT 11.8 MB
                  </span>
                </div>

                <div
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 21,
                    fontWeight: 800,
                    color: '#FFFFFF',
                    letterSpacing: '-0.02em',
                  }}
                >
                  Est. 14.2 MB → 2.4 MB{' '}
                  <span style={{color: '#6EE7B7'}}>(-83%)</span>
                </div>

                {/* Compression Reduction Visual Bar */}
                <div
                  style={{
                    height: 9,
                    borderRadius: 999,
                    background: 'rgba(255,255,255,0.14)',
                    overflow: 'hidden',
                  }}
                >
                  <div
                    style={{
                      width: `${compressedWidthPct}%`,
                      height: '100%',
                      borderRadius: 999,
                      background: `linear-gradient(90deg, ${MOLTEN_STAGE.emerald}, ${MOLTEN_STAGE.steelCyan})`,
                    }}
                  />
                </div>
                <div
                  style={{
                    display: 'flex',
                    justifyContent: 'space-between',
                    fontFamily: FONT_MONO,
                    fontSize: 11.5,
                    color: '#A7F3D0',
                  }}
                >
                  <span>Target Output: 2.4 MB WebP</span>
                  <span>Asal: 14.2 MB</span>
                </div>
              </div>

              {/* Strip EXIF GPS Toggle Row */}
              <div
                style={{
                  padding: '12px 15px',
                  borderRadius: 16,
                  background: 'rgba(255,255,255,0.06)',
                  border: '1px solid rgba(255,255,255,0.12)',
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  gap: 10,
                }}
              >
                <div style={{display: 'flex', alignItems: 'center', gap: 10}}>
                  <ShieldCheckIcon size={20} color={MOLTEN_STAGE.emerald} />
                  <div>
                    <div style={{fontSize: 15.5, fontWeight: 700}}>
                      Strip EXIF GPS
                    </div>
                    <div style={{fontSize: 12.5, color: MOLTEN_STAGE.textMuted}}>
                      Hapus lokasi kamera sebelum share
                    </div>
                  </div>
                </div>
                <div
                  style={{
                    width: 48,
                    height: 27,
                    borderRadius: 999,
                    background: MOLTEN_STAGE.emerald,
                    padding: 3,
                    display: 'flex',
                    justifyContent: 'flex-end',
                    alignItems: 'center',
                  }}
                >
                  <div
                    style={{
                      width: 21,
                      height: 21,
                      borderRadius: '50%',
                      background: '#FFFFFF',
                    }}
                  />
                </div>
              </div>

              {/* Compress Action Strip */}
              <div
                style={{
                  padding: '11px 16px',
                  borderRadius: 15,
                  background: MOLTEN_STAGE.moltenOrange,
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  color: '#FFFFFF',
                }}
              >
                <span style={{fontSize: 15, fontWeight: 800}}>
                  Kompres 4 Foto Sekarang
                </span>
                <span
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 13.5,
                    fontWeight: 800,
                  }}
                >
                  -83% Hemat
                </span>
              </div>
            </div>

            {/* Floating Card 2: Convert File */}
            <div
              style={{
                padding: '22px 20px',
                borderRadius: 26,
                background:
                  'linear-gradient(155deg, rgba(22, 31, 52, 0.96) 0%, rgba(13, 19, 34, 0.96) 100%)',
                border: `1.5px solid ${
                  convertFocus >= 0.5
                    ? MOLTEN_STAGE.steelCyan
                    : 'rgba(255,255,255,0.18)'
                }`,
                boxShadow:
                  convertFocus >= 0.5
                    ? '0 20px 48px rgba(0,0,0,0.48), 0 0 28px rgba(56,189,248,0.20)'
                    : '0 16px 36px rgba(0,0,0,0.40)',
                display: 'flex',
                flexDirection: 'column',
                gap: 15,
              }}
            >
              {/* Card Title */}
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  gap: 12,
                }}
              >
                <div style={{display: 'flex', alignItems: 'center', gap: 12}}>
                  <div
                    style={{
                      width: 46,
                      height: 46,
                      borderRadius: 15,
                      background: 'rgba(56, 189, 248, 0.20)',
                      border: '1px solid rgba(56, 189, 248, 0.45)',
                      display: 'flex',
                      alignItems: 'center',
                      justifyContent: 'center',
                    }}
                  >
                    <ConvertIcon size={23} color={MOLTEN_STAGE.steelCyan} />
                  </div>
                  <div>
                    <div style={{fontSize: 21, fontWeight: 800}}>
                      Convert File
                    </div>
                    <div
                      style={{
                        fontSize: 13.5,
                        color: MOLTEN_STAGE.textSecondary,
                        marginTop: 1,
                      }}
                    >
                      PDF, Gambar, Video &amp; Audio Lokal
                    </div>
                  </div>
                </div>

                <span
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 12.5,
                    fontWeight: 700,
                    padding: '5px 11px',
                    borderRadius: 999,
                    background: 'rgba(56, 189, 248, 0.16)',
                    border: '1px solid rgba(56, 189, 248, 0.40)',
                    color: MOLTEN_STAGE.steelCyan,
                  }}
                >
                  ZERO CLOUD
                </span>
              </div>

              {/* PDF & Image Convert Matrix */}
              <div
                style={{
                  padding: '13px 15px',
                  borderRadius: 18,
                  background: 'rgba(255,255,255,0.06)',
                  border: '1px solid rgba(255,255,255,0.12)',
                  display: 'flex',
                  flexDirection: 'column',
                  gap: 10,
                }}
              >
                <div
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 12,
                    fontWeight: 700,
                    color: MOLTEN_STAGE.amber,
                    letterSpacing: '0.06em',
                  }}
                >
                  DOCUMENT &amp; IMAGE ENGINE
                </div>
                <div style={{display: 'flex', flexWrap: 'wrap', gap: 8}}>
                  <div
                    style={{
                      padding: '8px 14px',
                      borderRadius: 12,
                      background: 'rgba(255, 107, 53, 0.22)',
                      border: `1px solid ${MOLTEN_STAGE.moltenOrange}`,
                      fontFamily: FONT_MONO,
                      fontSize: 13.5,
                      fontWeight: 800,
                      color: '#FFE4D6',
                    }}
                  >
                    Images ↔ PDF
                  </div>
                  <div
                    style={{
                      padding: '8px 14px',
                      borderRadius: 12,
                      background: 'rgba(255, 179, 0, 0.20)',
                      border: `1px solid ${MOLTEN_STAGE.amber}`,
                      fontFamily: FONT_MONO,
                      fontSize: 13.5,
                      fontWeight: 800,
                      color: '#FEF3C7',
                    }}
                  >
                    PDF → PNG
                  </div>
                  <div
                    style={{
                      padding: '8px 12px',
                      borderRadius: 12,
                      background: 'rgba(255,255,255,0.08)',
                      fontFamily: FONT_MONO,
                      fontSize: 13,
                      fontWeight: 700,
                      color: '#CBD5E1',
                    }}
                  >
                    JPG / WebP
                  </div>
                </div>
              </div>

              {/* Media3 Offline Video & Audio Pills */}
              <div
                style={{
                  padding: '14px 15px',
                  borderRadius: 18,
                  background:
                    'linear-gradient(135deg, rgba(56,189,248,0.14) 0%, rgba(79,70,229,0.14) 100%)',
                  border: '1px solid rgba(56, 189, 248, 0.35)',
                  display: 'flex',
                  flexDirection: 'column',
                  gap: 10,
                }}
              >
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                  }}
                >
                  <span
                    style={{
                      fontFamily: FONT_MONO,
                      fontSize: 12,
                      fontWeight: 700,
                      color: MOLTEN_STAGE.steelCyan,
                      letterSpacing: '0.06em',
                    }}
                  >
                    MEDIA3 TRANSFORMER OFFLINE
                  </span>
                  <span
                    style={{
                      fontFamily: FONT_MONO,
                      fontSize: 11.5,
                      fontWeight: 700,
                      color: '#CBD5E1',
                    }}
                  >
                    HW H.264 + AAC
                  </span>
                </div>

                <div style={{display: 'flex', flexWrap: 'wrap', gap: 8}}>
                  <div
                    style={{
                      padding: '8px 13px',
                      borderRadius: 12,
                      background: MOLTEN_STAGE.steelCyan,
                      color: '#061A28',
                      fontFamily: FONT_MONO,
                      fontSize: 13.5,
                      fontWeight: 800,
                    }}
                  >
                    Media3 Video 720p
                  </div>
                  <div
                    style={{
                      padding: '8px 13px',
                      borderRadius: 12,
                      background: 'rgba(56, 189, 248, 0.18)',
                      border: '1px solid rgba(56, 189, 248, 0.45)',
                      color: '#E0F2FE',
                      fontFamily: FONT_MONO,
                      fontSize: 13.5,
                      fontWeight: 800,
                    }}
                  >
                    480p MP4
                  </div>
                  <div
                    style={{
                      padding: '8px 13px',
                      borderRadius: 12,
                      background: 'rgba(16, 185, 129, 0.20)',
                      border: '1px solid rgba(16, 185, 129, 0.50)',
                      color: '#A7F3D0',
                      fontFamily: FONT_MONO,
                      fontSize: 13.5,
                      fontWeight: 800,
                    }}
                  >
                    .M4A Audio
                  </div>
                </div>
              </div>

              {/* Offline Output Summary Strip */}
              <div
                style={{
                  padding: '11px 14px',
                  borderRadius: 14,
                  background: 'rgba(255,255,255,0.05)',
                  border: '1px solid rgba(255,255,255,0.10)',
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  fontFamily: FONT_MONO,
                  fontSize: 12.5,
                  color: '#CBD5E1',
                }}
              >
                <span>Output: /Download/FerroFiles</span>
                <span style={{color: MOLTEN_STAGE.steelCyan, fontWeight: 800}}>
                  Zero Watermark
                </span>
              </div>
            </div>
            </div>
          </div>
        </PhoneFrame>
      </div>
    </SceneEnvelope>
  );
};
