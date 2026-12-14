import React from 'react';
import {interpolate, useCurrentFrame, useVideoConfig} from 'remotion';
import {APP_THEMES, FONT_MONO, FONT_SANS, MOLTEN_STAGE} from './theme';
import {
  ArchiveZipIcon,
  CloudIcon,
  LockIcon,
  SdCardIcon,
  SmartphoneIcon,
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

const STORAGE_CATEGORIES = [
  {label: 'Videos', size: '34.2 GB', color: '#FF6B35', share: 34.2 / 87.0},
  {label: 'Photos', size: '24.8 GB', color: '#38BDF8', share: 24.8 / 87.0},
  {label: 'Archives', size: '16.5 GB', color: '#FFB300', share: 16.5 / 87.0},
  {label: 'Documents', size: '11.5 GB', color: '#4F46E5', share: 11.5 / 87.0},
];

function buildWavePath(
  width: number,
  height: number,
  waterLevelY: number,
  phase: number,
  amp: number
): string {
  const pts: string[] = [`M 0 ${height}`, `L 0 ${waterLevelY.toFixed(1)}`];
  const step = 6;
  for (let x = 0; x <= width; x += step) {
    const y = waterLevelY + Math.sin((x / width) * Math.PI * 2 + phase) * amp;
    pts.push(`L ${x} ${y.toFixed(1)}`);
  }
  pts.push(`L ${width} ${height}`, 'Z');
  return pts.join(' ');
}

export const Scene4CleanerStorage: React.FC = () => {
  const frame = useCurrentFrame();
  const {durationInFrames} = useVideoConfig();
  const phoneEnter = reveal(frame, 2, 18, EASE_OUT);

  // Proportional sweep aligned with VO_4:
  // 0..42% Cleaner & Archive -> 42..50% Sweep -> 50..100% Storage Gauge + Vault + Cloud SFTP
  const sweepStart = Math.round(durationInFrames * 0.40);
  const sweepEnd = Math.round(durationInFrames * 0.50);
  const sweepP = interpolate(frame, [sweepStart, sweepEnd], [0, 1], {
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
    easing: EASE_IN_OUT,
  });

  const activeNav = sweepP < 0.5 ? 'cleaner' : 'storage';
  const cleanerX = -sweepP * 760;
  const storageX = (1 - sweepP) * 760;

  // Dynamic caption fade between Phase A (Cleaner + Archive) and Phase B (Storage Dashboard)
  const phaseBVisible = sweepP;
  const phaseAVisible = 1 - sweepP;

  // Storage donut & fluid wave progress
  const fillStart = sweepStart + 4;
  const fillEnd = Math.round(durationInFrames * 0.66);
  const storageFill = interpolate(frame, [fillStart, fillEnd], [0.05, 0.68], {
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
    easing: EASE_OUT,
  });
  const wavePhase = frame * 0.14;

  // Donut ring geometry
  const ringSize = 222;
  const center = ringSize / 2;
  const radius = 92;
  const circumference = 2 * Math.PI * radius;
  const totalUsedSweep = storageFill * circumference;

  let cumulativeOffset = 0;

  // Fluid wave circle geometry
  const waveSize = 162;
  const waterY = waveSize * (1 - storageFill);
  const wavePath1 = buildWavePath(waveSize, waveSize, waterY, wavePhase, 7);
  const wavePath2 = buildWavePath(
    waveSize,
    waveSize,
    waterY + 3,
    -wavePhase + 1.5,
    5.5
  );

  return (
    <SceneEnvelope
      durationInFrames={durationInFrames}
      fadeInFrames={14}
      fadeOutFrames={14}
    >
      {/* Editorial Top Caption adapting cleanly across Cleaner -> Storage */}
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
          03 • CLEANER, ARCHIVE &amp; STORAGE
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
              BLAKE3 Duplicate Engine • Native ZIP / 7z / RAR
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
              Dashboard Storage Visual
            </div>
            <div
              style={{
                fontFamily: FONT_SANS,
                fontSize: 25,
                fontWeight: 500,
                color: MOLTEN_STAGE.textSecondary,
              }}
            >
              Fluid Wave Gauge • Private Vault XChaCha20 • Cloud SFTP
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
        <PhoneFrame surface={MOLTEN_SURFACE} activeNav={activeNav}>
          {/* PHASE A: Cleaner + BLAKE3 Duplicates + Full Archive */}
          <div
            style={{
              position: 'absolute',
              inset: 0,
              padding: '6px 20px 116px',
              transform: `translateX(${cleanerX}px)`,
              opacity: 1 - sweepP,
              display: 'flex',
              flexDirection: 'column',
              gap: 13,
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
                {label: 'Large Files', active: false},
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
                  }}
                >
                  {tab.label}
                </div>
              ))}
            </div>

            {/* Save 1.8 GB Highlight Card */}
            <div
              style={{
                padding: '18px 20px',
                borderRadius: 22,
                background:
                  'linear-gradient(135deg, rgba(16,185,129,0.20) 0%, rgba(56,189,248,0.12) 100%)',
                border: '1.5px solid rgba(16, 185, 129, 0.50)',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
              }}
            >
              <div>
                <div
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 13.5,
                    fontWeight: 700,
                    color: '#6EE7B7',
                    letterSpacing: '0.06em',
                  }}
                >
                  2-STAGE BLAKE3 VERIFIED
                </div>
                <div style={{fontSize: 22, fontWeight: 800, marginTop: 4}}>
                  34 Exact Duplicates Found
                </div>
              </div>
              <div
                style={{
                  padding: '10px 18px',
                  borderRadius: 16,
                  background: MOLTEN_STAGE.emerald,
                  color: '#022C22',
                  fontFamily: FONT_MONO,
                  fontSize: 18,
                  fontWeight: 800,
                  whiteSpace: 'nowrap',
                }}
              >
                Save 1.8 GB
              </div>
            </div>

            {/* Duplicate Group 1 with Full Paths */}
            {[
              {
                name: 'video_master_4k.mp4',
                size: '612 MB × 2',
                keep: '/storage/emulated/0/DCIM/Camera/video_master_4k.mp4',
                dup: '/storage/emulated/0/WhatsApp/Media/Sent/video_master_4k.mp4',
              },
              {
                name: 'project_backup_dec26.7z',
                size: '480 MB × 2',
                keep: '/storage/emulated/0/Archives/project_backup_dec26.7z',
                dup: '/storage/emulated/0/Download/project_backup_dec26.7z',
              },
            ].map((grp) => (
              <div
                key={grp.name}
                style={{
                  padding: '15px 16px',
                  borderRadius: 20,
                  background: MOLTEN_SURFACE.cardBg,
                  border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
                  display: 'flex',
                  flexDirection: 'column',
                  gap: 9,
                }}
              >
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                  }}
                >
                  <span style={{fontSize: 17.5, fontWeight: 700}}>
                    {grp.name}
                  </span>
                  <span
                    style={{
                      fontFamily: FONT_MONO,
                      fontSize: 14,
                      fontWeight: 700,
                      color: MOLTEN_STAGE.moltenOrange,
                    }}
                  >
                    {grp.size}
                  </span>
                </div>

                <div
                  style={{
                    padding: '8px 11px',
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
                  KEEP: {grp.keep}
                </div>

                <div
                  style={{
                    padding: '8px 11px',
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
                  DEL : {grp.dup}
                </div>
              </div>
            ))}

            {/* Full Archive Support Card */}
            <div
              style={{
                padding: '16px 18px',
                borderRadius: 22,
                background: 'rgba(255, 179, 0, 0.12)',
                border: '1.5px solid rgba(255, 179, 0, 0.48)',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 14,
              }}
            >
              <div style={{display: 'flex', alignItems: 'center', gap: 12}}>
                <div
                  style={{
                    width: 46,
                    height: 46,
                    borderRadius: 14,
                    background: 'rgba(255, 179, 0, 0.20)',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                  }}
                >
                  <ArchiveZipIcon size={24} color={MOLTEN_STAGE.amber} />
                </div>
                <div>
                  <div style={{fontSize: 18, fontWeight: 800, color: '#FEF3C7'}}>
                    Full Archive Engine
                  </div>
                  <div style={{fontSize: 13.5, color: '#FDE68A', marginTop: 2}}>
                    Smart Extract • Compress • Multi-part
                  </div>
                </div>
              </div>

              <div
                style={{
                  padding: '8px 14px',
                  borderRadius: 14,
                  background: MOLTEN_STAGE.amber,
                  color: '#1F1600',
                  fontFamily: FONT_MONO,
                  fontSize: 14,
                  fontWeight: 800,
                  whiteSpace: 'nowrap',
                }}
              >
                ZIP / 7z / RAR
              </div>
            </div>

            {/* Smart Cleanup / Junk & Cache Sweep Row */}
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
                  142 .tmp / .log • 18 empty dirs ready to sweep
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
          </div>

          {/* PHASE B: Animated Storage Dashboard */}
          <div
            style={{
              position: 'absolute',
              inset: 0,
              padding: '6px 20px 116px',
              transform: `translateX(${storageX}px)`,
              opacity: sweepP,
              display: 'flex',
              flexDirection: 'column',
              gap: 13,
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
                Storage Dashboard
              </span>
              <span
                style={{
                  fontFamily: FONT_MONO,
                  fontSize: 13.5,
                  fontWeight: 700,
                  padding: '5px 12px',
                  borderRadius: 999,
                  background: 'rgba(255, 107, 53, 0.18)',
                  border: `1px solid ${MOLTEN_STAGE.moltenOrange}`,
                  color: MOLTEN_STAGE.moltenOrange,
                }}
              >
                Rust Native
              </span>
            </div>

            {/* Volume Switcher Chips */}
            <div style={{display: 'flex', gap: 10}}>
              <div
                style={{
                  padding: '8px 15px',
                  borderRadius: 999,
                  background: MOLTEN_STAGE.moltenOrange,
                  display: 'flex',
                  alignItems: 'center',
                  gap: 7,
                  fontSize: 14.5,
                  fontWeight: 700,
                  color: '#FFFFFF',
                }}
              >
                <SmartphoneIcon size={15} color="#FFFFFF" />
                <span>Internal Storage</span>
              </div>
              <div
                style={{
                  padding: '8px 15px',
                  borderRadius: 999,
                  background: MOLTEN_SURFACE.cardBg,
                  border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
                  display: 'flex',
                  alignItems: 'center',
                  gap: 7,
                  fontSize: 14.5,
                  fontWeight: 600,
                  color: '#CBD5E1',
                }}
              >
                <SdCardIcon size={15} color="#CBD5E1" />
                <span>MicroSD 256 GB</span>
              </div>
            </div>

            {/* Animated Fluid Wave + Multi-Segment Donut Card */}
            <div
              style={{
                padding: '18px 18px 16px',
                borderRadius: 24,
                background: MOLTEN_SURFACE.cardBg,
                border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
                display: 'flex',
                flexDirection: 'column',
                alignItems: 'center',
                gap: 14,
              }}
            >
              {/* Gauge Container */}
              <div
                style={{
                  width: ringSize,
                  height: ringSize,
                  position: 'relative',
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'center',
                }}
              >
                {/* Inner Fluid Wave Circle */}
                <div
                  style={{
                    width: waveSize,
                    height: waveSize,
                    borderRadius: '50%',
                    overflow: 'hidden',
                    background: 'rgba(255,255,255,0.06)',
                    position: 'relative',
                  }}
                >
                  <svg
                    width={waveSize}
                    height={waveSize}
                    viewBox={`0 0 ${waveSize} ${waveSize}`}
                    style={{display: 'block'}}
                  >
                    <path d={wavePath1} fill="rgba(255, 107, 53, 0.44)" />
                    <path d={wavePath2} fill="rgba(56, 189, 248, 0.34)" />
                  </svg>
                </div>

                {/* Outer Multi-Segment Donut Ring */}
                <svg
                  width={ringSize}
                  height={ringSize}
                  viewBox={`0 0 ${ringSize} ${ringSize}`}
                  style={{
                    position: 'absolute',
                    inset: 0,
                    transform: 'rotate(-90deg)',
                  }}
                >
                  <circle
                    cx={center}
                    cy={center}
                    r={radius}
                    fill="none"
                    stroke="rgba(255,255,255,0.14)"
                    strokeWidth={16}
                  />
                  {STORAGE_CATEGORIES.map((cat) => {
                    const segLen = Math.max(0, cat.share * totalUsedSweep - 4);
                    const dashOffset = -cumulativeOffset;
                    cumulativeOffset += cat.share * totalUsedSweep;
                    return (
                      <circle
                        key={cat.label}
                        cx={center}
                        cy={center}
                        r={radius}
                        fill="none"
                        stroke={cat.color}
                        strokeWidth={16}
                        strokeDasharray={`${segLen} ${circumference}`}
                        strokeDashoffset={dashOffset}
                        strokeLinecap="butt"
                      />
                    );
                  })}
                </svg>

                {/* Center Percentage Readout */}
                <div
                  style={{
                    position: 'absolute',
                    display: 'flex',
                    flexDirection: 'column',
                    alignItems: 'center',
                  }}
                >
                  <span
                    style={{
                      fontFamily: FONT_MONO,
                      fontSize: 34,
                      fontWeight: 800,
                      color: '#F8FAFC',
                      lineHeight: 1.05,
                    }}
                  >
                    {Math.round(storageFill * 100)}%
                  </span>
                  <span
                    style={{
                      fontSize: 14,
                      fontWeight: 600,
                      color: '#CBD5E1',
                    }}
                  >
                    Used
                  </span>
                </div>
              </div>

              {/* 3 Stat Pills */}
              <div style={{display: 'flex', width: '100%', gap: 10}}>
                {[
                  {label: 'Used', val: '87.0 GB'},
                  {label: 'Free', val: '41.0 GB'},
                  {label: 'Total', val: '128 GB'},
                ].map((stat) => (
                  <div
                    key={stat.label}
                    style={{
                      flex: 1,
                      padding: '10px 8px',
                      borderRadius: 15,
                      background: 'rgba(255,255,255,0.07)',
                      textAlign: 'center',
                    }}
                  >
                    <div style={{fontSize: 13, color: '#94A3B8'}}>
                      {stat.label}
                    </div>
                    <div
                      style={{
                        fontFamily: FONT_MONO,
                        fontSize: 16.5,
                        fontWeight: 800,
                        marginTop: 2,
                      }}
                    >
                      {stat.val}
                    </div>
                  </div>
                ))}
              </div>
            </div>

            {/* Private Vault XChaCha20 & Cloud & SFTP 2-Column Cards */}
            <div style={{display: 'flex', gap: 12}}>
              <div
                style={{
                  flex: 1,
                  padding: '15px 16px',
                  borderRadius: 21,
                  background: MOLTEN_SURFACE.cardBg,
                  border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
                  display: 'flex',
                  flexDirection: 'column',
                  gap: 8,
                }}
              >
                <div
                  style={{
                    width: 40,
                    height: 40,
                    borderRadius: 13,
                    background: 'rgba(255, 107, 53, 0.20)',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                  }}
                >
                  <LockIcon size={21} color={MOLTEN_STAGE.moltenOrange} />
                </div>
                <div style={{fontSize: 18, fontWeight: 800}}>
                  Private Vault
                </div>
                <div
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 12.5,
                    fontWeight: 600,
                    color: MOLTEN_STAGE.moltenOrangeSoft,
                  }}
                >
                  XChaCha20 • Biometric
                </div>
              </div>

              <div
                style={{
                  flex: 1,
                  padding: '15px 16px',
                  borderRadius: 21,
                  background: MOLTEN_SURFACE.cardBg,
                  border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
                  display: 'flex',
                  flexDirection: 'column',
                  gap: 8,
                }}
              >
                <div
                  style={{
                    width: 40,
                    height: 40,
                    borderRadius: 13,
                    background: 'rgba(56, 189, 248, 0.20)',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                  }}
                >
                  <CloudIcon size={21} color={MOLTEN_STAGE.steelCyan} />
                </div>
                <div style={{fontSize: 18, fontWeight: 800}}>
                  Cloud &amp; SFTP
                </div>
                <div
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 12.5,
                    fontWeight: 600,
                    color: MOLTEN_STAGE.steelCyan,
                  }}
                >
                  SFTP • WebDAV • Cloud
                </div>
              </div>
            </div>

            {/* Category Breakdown Mini Bars */}
            <div
              style={{
                padding: '14px 18px',
                borderRadius: 21,
                background: MOLTEN_SURFACE.cardBg,
                border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
                display: 'flex',
                flexDirection: 'column',
                gap: 9,
              }}
            >
              <div style={{fontSize: 16.5, fontWeight: 800}}>
                Category Breakdown
              </div>
              {STORAGE_CATEGORIES.map((cat) => (
                <div
                  key={cat.label}
                  style={{display: 'flex', flexDirection: 'column', gap: 4}}
                >
                  <div
                    style={{
                      display: 'flex',
                      justifyContent: 'space-between',
                      fontSize: 13.5,
                    }}
                  >
                    <span style={{fontWeight: 600, color: '#E2E8F0'}}>
                      {cat.label}
                    </span>
                    <span
                      style={{
                        fontFamily: FONT_MONO,
                        fontWeight: 700,
                        color: '#CBD5E1',
                      }}
                    >
                      {cat.size}
                    </span>
                  </div>
                  <div
                    style={{
                      height: 6,
                      borderRadius: 999,
                      background: 'rgba(255,255,255,0.10)',
                      overflow: 'hidden',
                    }}
                  >
                    <div
                      style={{
                        width: `${Math.round(cat.share * 100)}%`,
                        height: '100%',
                        borderRadius: 999,
                        background: cat.color,
                      }}
                    />
                  </div>
                </div>
              ))}
            </div>
          </div>
        </PhoneFrame>
      </div>
    </SceneEnvelope>
  );
};
