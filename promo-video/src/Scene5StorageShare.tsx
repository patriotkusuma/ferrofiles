import React from 'react';
import {interpolate, useCurrentFrame, useVideoConfig} from 'remotion';
import {APP_THEMES, FONT_MONO, FONT_SANS, MOLTEN_STAGE} from './theme';
import {
  BluetoothIcon,
  CloudIcon,
  GlobeIcon,
  HotspotIcon,
  LockIcon,
  SdCardIcon,
  ShieldCheckIcon,
  SmartphoneIcon,
  SparkleAutoIcon,
  WifiDropIcon,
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

const TRANSFER_MODES = [
  {id: 'smart', label: 'Otomatis (Smart)', active: true},
  {id: 'lan', label: 'LAN', active: false},
  {id: 'hotspot', label: 'Luring', active: false},
  {id: 'internet', label: 'Internet', active: false},
] as const;

const RADAR_PLATFORMS = [
  {label: 'iPhone Safari', color: '#38BDF8'},
  {label: 'Windows', color: '#60A5FA'},
  {label: 'Mac', color: '#A78BFA'},
  {label: 'Android', color: '#10B981'},
] as const;

const SMART_PATHWAYS = [
  {label: 'Wi-Fi LAN', color: '#10B981'},
  {label: 'BLE Radar Standby', color: '#38BDF8'},
  {label: 'Auto Hotspot AP', color: '#FFB300'},
  {label: 'Tunnel PIN 4829', color: '#A855F7'},
] as const;

const NEARBY_PEERS = [
  {
    name: 'iPhone 16 Pro (Safari)',
    badge: 'IOS',
    endpoint: '192.168.1.41:8765',
    badgeColor: '#38BDF8',
  },
  {
    name: 'ThinkPad Studio PC',
    badge: 'WIN',
    endpoint: '192.168.1.18:8765',
    badgeColor: '#10B981',
  },
];

// Deterministic 21x21 QR matrix (Version 1 layout with 3 finder squares + timing + data modules)
const QR_MATRIX: string[] = [
  '111111101011011111111',
  '100000100101001000001',
  '101110101110101011101',
  '101110100101101011101',
  '101110101010101011101',
  '100000101100101000001',
  '111111101010101111111',
  '000000001101000000000',
  '101101110110110101101',
  '010010001001001110010',
  '110110101110101011101',
  '011001010010110100110',
  '101101101101011101001',
  '000000001011001011010',
  '111111100101101100111',
  '100000101110010011001',
  '101110101001111101110',
  '101110100110100110011',
  '101110101101011001101',
  '100000100110110110010',
  '111111101011001011101',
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

export const Scene5StorageShare: React.FC = () => {
  const frame = useCurrentFrame();
  const {durationInFrames} = useVideoConfig();
  const phoneEnter = reveal(frame, 2, 18, EASE_OUT);

  // Proportional sweep aligned with VO_5 (342 frames, VO starts local 12, 10.80s):
  // 0.00..0.35 Phase A: Animated Storage Dashboard ("Pantau storage animatif,")
  // 0.35..1.00 Phase B: Batch 10 Smart Auto FerroDrop + Private Vault + Cloud SFTP
  const sweepStart = Math.round(durationInFrames * 0.28);
  const sweepEnd = Math.round(durationInFrames * 0.35);
  const sweepP = interpolate(frame, [sweepStart, sweepEnd], [0, 1], {
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
    easing: EASE_IN_OUT,
  });

  const phaseAVisible = 1 - sweepP;
  const phaseBVisible = sweepP;
  const storageX = -sweepP * 760;
  const dropX = (1 - sweepP) * 760;

  // Storage donut & fluid wave progress during Phase A
  const storageFill = interpolate(
    frame,
    [4, Math.round(durationInFrames * 0.22)],
    [0.08, 0.68],
    {
      extrapolateLeft: 'clamp',
      extrapolateRight: 'clamp',
      easing: EASE_OUT,
    }
  );
  const wavePhase = frame * 0.14;

  // Donut ring geometry
  const ringSize = 232;
  const center = ringSize / 2;
  const radius = 96;
  const circumference = 2 * Math.PI * radius;
  const totalUsedSweep = storageFill * circumference;

  let cumulativeOffset = 0;

  // Fluid wave circle geometry
  const waveSize = 170;
  const waterY = waveSize * (1 - storageFill);
  const wavePath1 = buildWavePath(waveSize, waveSize, waterY, wavePhase, 7);
  const wavePath2 = buildWavePath(
    waveSize,
    waveSize,
    waterY + 3,
    -wavePhase + 1.5,
    5.5
  );

  // Smart Auto pathway transition (Dekat BLE -> Auto Hotspot vs Jauh -> Tunnel Internet)
  const routeSwitchP = interpolate(
    frame,
    [Math.round(durationInFrames * 0.50), Math.round(durationInFrames * 0.62)],
    [0, 1],
    {
      extrapolateLeft: 'clamp',
      extrapolateRight: 'clamp',
      easing: EASE_IN_OUT,
    }
  );

  // Vault / Cloud SFTP focus highlight in final clause ("lengkap brankas enkripsi dan cloud SFTP!")
  const securityFocus = interpolate(
    frame,
    [Math.round(durationInFrames * 0.70), Math.round(durationInFrames * 0.78)],
    [0, 1],
    {
      extrapolateLeft: 'clamp',
      extrapolateRight: 'clamp',
      easing: EASE_IN_OUT,
    }
  );
  const radarPulse = 0.65 + 0.35 * Math.sin(frame * 0.22);

  return (
    <SceneEnvelope
      durationInFrames={durationInFrames}
      fadeInFrames={14}
      fadeOutFrames={14}
    >
      {/* Editorial Top Caption adapting cleanly across Storage -> FerroDrop & Vault */}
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
            border: `1px solid ${MOLTEN_STAGE.steelCyan}55`,
            fontFamily: FONT_MONO,
            fontSize: 18,
            fontWeight: 600,
            letterSpacing: '0.08em',
            color: MOLTEN_STAGE.steelCyan,
            marginBottom: 18,
          }}
        >
          04 • STORAGE, FERRODROP &amp; VAULT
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
              Dashboard Storage Animatif
            </div>
            <div
              style={{
                fontFamily: FONT_SANS,
                fontSize: 25,
                fontWeight: 500,
                color: MOLTEN_STAGE.textSecondary,
              }}
            >
              Fluid Wave Gauge • Multi-Segment Donut • Multi-Volume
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
              FerroDrop, Vault &amp; SFTP
            </div>
            <div
              style={{
                fontFamily: FONT_SANS,
                fontSize: 25,
                fontWeight: 500,
                color: MOLTEN_STAGE.textSecondary,
              }}
            >
              Smart Share 1-Ketukan (LAN / Luring / Tunnel) • Vault &amp; SFTP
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
        <PhoneFrame surface={MOLTEN_SURFACE} activeNav="storage">
          {/* PHASE A: Animated Storage Dashboard */}
          <div
            style={{
              position: 'absolute',
              inset: 0,
              padding: '6px 20px 116px',
              transform: `translateX(${storageX}px)`,
              opacity: phaseAVisible,
              display: 'flex',
              flexDirection: 'column',
              gap: 14,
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

            <div
              style={{
                flex: 1,
                display: 'flex',
                flexDirection: 'column',
                justifyContent: 'flex-start',
                gap: 18,
              }}
            >

            {/* Animated Fluid Wave + Multi-Segment Donut Card */}
            <div
              style={{
                padding: '20px 18px 18px',
                borderRadius: 24,
                background: MOLTEN_SURFACE.cardBg,
                border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
                display: 'flex',
                flexDirection: 'column',
                alignItems: 'center',
                gap: 15,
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

              {/* Explicit Storage Summary Badge */}
              <div
                style={{
                  padding: '7px 16px',
                  borderRadius: 999,
                  background: 'rgba(56, 189, 248, 0.14)',
                  border: '1px solid rgba(56, 189, 248, 0.36)',
                  fontFamily: FONT_MONO,
                  fontSize: 15,
                  fontWeight: 700,
                  color: MOLTEN_STAGE.steelCyan,
                }}
              >
                68% Used • 87 / 128 GB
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

            {/* Category Breakdown Mini Bars */}
            <div
              style={{
                padding: '18px 20px',
                borderRadius: 22,
                background: MOLTEN_SURFACE.cardBg,
                border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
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
                }}
              >
                <span style={{fontSize: 17.5, fontWeight: 800}}>
                  Category Breakdown
                </span>
                <span
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 12.5,
                    color: MOLTEN_STAGE.textMuted,
                  }}
                >
                  SQLite WAL Real-Time
                </span>
              </div>
              {STORAGE_CATEGORIES.map((cat) => (
                <div
                  key={cat.label}
                  style={{display: 'flex', flexDirection: 'column', gap: 5}}
                >
                  <div
                    style={{
                      display: 'flex',
                      justifyContent: 'space-between',
                      fontSize: 14,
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
                      height: 7,
                      borderRadius: 999,
                      background: 'rgba(255,255,255,0.10)',
                      overflow: 'hidden',
                    }}
                  >
                    <div
                      style={{
                        width: `${Math.round(
                          cat.share * 100 * (storageFill / 0.68)
                        )}%`,
                        height: '100%',
                        borderRadius: 999,
                        background: cat.color,
                      }}
                    />
                  </div>
                </div>
              ))}

              {/* Top Heavy Folders Strip */}
              <div
                style={{
                  marginTop: 6,
                  paddingTop: 12,
                  borderTop: '1px solid rgba(255,255,255,0.10)',
                  display: 'flex',
                  gap: 8,
                }}
              >
                {[
                  {dir: 'DCIM/Camera', sz: '29.4 GB'},
                  {dir: 'Downloads', sz: '18.2 GB'},
                  {dir: 'Documents', sz: '14.6 GB'},
                ].map((f) => (
                  <div
                    key={f.dir}
                    style={{
                      flex: 1,
                      padding: '8px 10px',
                      borderRadius: 12,
                      background: 'rgba(255,255,255,0.06)',
                      border: '1px solid rgba(255,255,255,0.10)',
                    }}
                  >
                    <div
                      style={{
                        fontFamily: FONT_MONO,
                        fontSize: 11,
                        color: MOLTEN_STAGE.textMuted,
                      }}
                    >
                      {f.dir}
                    </div>
                    <div
                      style={{
                        fontFamily: FONT_MONO,
                        fontSize: 13.5,
                        fontWeight: 800,
                        color: '#F8FAFC',
                        marginTop: 2,
                      }}
                    >
                      {f.sz}
                    </div>
                  </div>
                ))}
              </div>
            </div>

            {/* Rust Indexer & Multi-Volume Telemetry Card */}
            <div
              style={{
                padding: '16px 18px',
                borderRadius: 20,
                background:
                  'linear-gradient(135deg, rgba(56,189,248,0.14) 0%, rgba(255,107,53,0.12) 100%)',
                border: '1px solid rgba(56, 189, 248, 0.34)',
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
                    fontSize: 12,
                    fontWeight: 700,
                    color: MOLTEN_STAGE.steelCyan,
                    letterSpacing: '0.06em',
                  }}
                >
                  RUST PARALLEL SCANNER
                </div>
                <div style={{fontSize: 17.5, fontWeight: 800, marginTop: 2}}>
                  142,840 File Terindeks Real-Time
                </div>
              </div>
              <span
                style={{
                  fontFamily: FONT_MONO,
                  fontSize: 13.5,
                  fontWeight: 800,
                  padding: '7px 13px',
                  borderRadius: 12,
                  background: 'rgba(16, 185, 129, 0.20)',
                  border: '1px solid rgba(16, 185, 129, 0.48)',
                  color: '#6EE7B7',
                  whiteSpace: 'nowrap',
                }}
              >
                3.8s • FTS5
              </span>
            </div>
            </div>
          </div>

          {/* PHASE B: Batch 10 Smart Auto FerroDrop + Private Vault + Cloud SFTP */}
          <div
            style={{
              position: 'absolute',
              inset: 0,
              padding: '6px 20px 116px',
              transform: `translateX(${dropX}px)`,
              opacity: phaseBVisible,
              display: 'flex',
              flexDirection: 'column',
              gap: 12,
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
              <span style={{fontSize: 22.5, fontWeight: 800}}>
                FerroDrop &amp; Security
              </span>
              <span
                style={{
                  fontFamily: FONT_MONO,
                  fontSize: 12.5,
                  fontWeight: 800,
                  padding: '5px 12px',
                  borderRadius: 999,
                  background: 'rgba(16, 185, 129, 0.16)',
                  border: '1px solid rgba(16, 185, 129, 0.48)',
                  color: '#6EE7B7',
                }}
              >
                SMART AUTO
              </span>
            </div>

            {/* Batch 10 Mode Selector Strip */}
            <div
              style={{
                padding: 5,
                borderRadius: 18,
                background: MOLTEN_SURFACE.cardBg,
                border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
                display: 'flex',
                alignItems: 'center',
                gap: 7,
              }}
            >
              {TRANSFER_MODES.map((mode) => {
                const IconComp =
                  mode.id === 'smart'
                    ? SparkleAutoIcon
                    : mode.id === 'lan'
                      ? WifiDropIcon
                      : mode.id === 'hotspot'
                        ? HotspotIcon
                        : GlobeIcon;
                return (
                  <div
                    key={mode.id}
                    style={{
                      flex: mode.active ? 1.45 : 1,
                      padding: '8px 10px',
                      borderRadius: 13,
                      background: mode.active
                        ? MOLTEN_STAGE.moltenOrange
                        : 'rgba(255,255,255,0.05)',
                      border: `1px solid ${
                        mode.active
                          ? MOLTEN_STAGE.moltenOrange
                          : 'rgba(255,255,255,0.10)'
                      }`,
                      display: 'flex',
                      alignItems: 'center',
                      justifyContent: 'center',
                      gap: 6,
                      fontSize: 13.5,
                      fontWeight: mode.active ? 800 : 600,
                      color: mode.active ? '#FFFFFF' : '#CBD5E1',
                      whiteSpace: 'nowrap',
                    }}
                  >
                    <IconComp
                      size={15}
                      color={mode.active ? '#FFFFFF' : '#94A3B8'}
                    />
                    <span>{mode.label}</span>
                  </div>
                );
              })}
            </div>

            <div
              style={{
                flex: 1,
                display: 'flex',
                flexDirection: 'column',
                justifyContent: 'space-between',
                gap: 14,
              }}
            >
              {/* Unified Smart Auto QR Card */}
              <div
                style={{
                  padding: '20px 18px',
                  borderRadius: 24,
                  background:
                    'linear-gradient(155deg, rgba(24, 33, 56, 0.96) 0%, rgba(14, 20, 35, 0.96) 100%)',
                  border: `1.5px solid ${
                    securityFocus < 0.5
                      ? MOLTEN_STAGE.steelCyan
                      : 'rgba(56, 189, 248, 0.30)'
                  }`,
                  boxShadow:
                    securityFocus < 0.5
                      ? '0 18px 42px rgba(0,0,0,0.45), 0 0 26px rgba(56,189,248,0.18)'
                      : '0 14px 32px rgba(0,0,0,0.38)',
                  display: 'flex',
                  flexDirection: 'column',
                  gap: 14,
                }}
              >
                {/* Card Top Row */}
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    gap: 10,
                  }}
                >
                  <div style={{display: 'flex', alignItems: 'center', gap: 11}}>
                    <div
                      style={{
                        width: 40,
                        height: 40,
                        borderRadius: 13,
                        background: 'rgba(56, 189, 248, 0.18)',
                        border: '1px solid rgba(56, 189, 248, 0.45)',
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: 'center',
                      }}
                    >
                      <SparkleAutoIcon size={20} color={MOLTEN_STAGE.steelCyan} />
                    </div>
                    <div>
                      <div style={{fontSize: 19, fontWeight: 800}}>
                        Smart Auto Transfer
                      </div>
                      <div
                        style={{
                          fontSize: 12.5,
                          color: MOLTEN_STAGE.textSecondary,
                        }}
                      >
                        1 QR Pintar • Pilih Jalur Terbaik Otomatis
                      </div>
                    </div>
                  </div>

                  <div
                    style={{
                      padding: '5px 10px',
                      borderRadius: 999,
                      background: 'rgba(16, 185, 129, 0.18)',
                      border: '1px solid rgba(16, 185, 129, 0.50)',
                      display: 'flex',
                      alignItems: 'center',
                      gap: 6,
                      fontFamily: FONT_MONO,
                      fontSize: 11.5,
                      fontWeight: 800,
                      color: '#6EE7B7',
                      whiteSpace: 'nowrap',
                    }}
                  >
                    <span
                      style={{
                        width: 7,
                        height: 7,
                        borderRadius: '50%',
                        background: '#10B981',
                      }}
                    />
                    LIVE
                  </div>
                </div>

                {/* Live Pathway Status Badges */}
                <div style={{display: 'flex', flexWrap: 'wrap', gap: 7}}>
                  {SMART_PATHWAYS.map((pathway) => (
                    <div
                      key={pathway.label}
                      style={{
                        padding: '5px 10px',
                        borderRadius: 999,
                        background: `${pathway.color}1C`,
                        border: `1px solid ${pathway.color}55`,
                        display: 'flex',
                        alignItems: 'center',
                        gap: 5,
                        fontFamily: FONT_MONO,
                        fontSize: 11.5,
                        fontWeight: 700,
                        color: '#F8FAFC',
                        whiteSpace: 'nowrap',
                      }}
                    >
                      <span
                        style={{
                          width: 6,
                          height: 6,
                          borderRadius: '50%',
                          background: pathway.color,
                        }}
                      />
                      <span>{pathway.label}</span>
                    </div>
                  ))}
                </div>

                {/* Unified Smart QR Code (FERRODROP1:...) + Connection Details */}
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    gap: 15,
                  }}
                >
                  {/* Crisp Vector SVG QR Code */}
                  <div
                    style={{
                      width: 170,
                      height: 170,
                      padding: 10,
                      borderRadius: 20,
                      background: '#FFFFFF',
                      boxShadow: '0 10px 26px rgba(0,0,0,0.42)',
                      flexShrink: 0,
                      display: 'flex',
                      alignItems: 'center',
                      justifyContent: 'center',
                    }}
                  >
                    <svg
                      width="150"
                      height="150"
                      viewBox="0 0 21 21"
                      shapeRendering="crispEdges"
                    >
                      <rect width="21" height="21" fill="#FFFFFF" />
                      {QR_MATRIX.map((row, y) =>
                        row.split('').map((cell, x) =>
                          cell === '1' ? (
                            <rect
                              key={`${x}-${y}`}
                              x={x}
                              y={y}
                              width={1}
                              height={1}
                              fill="#0B101B"
                            />
                          ) : null
                        )
                      )}
                    </svg>
                  </div>

                  {/* Smart Payload + PIN + Summary */}
                  <div
                    style={{
                      flex: 1,
                      minWidth: 0,
                      display: 'flex',
                      flexDirection: 'column',
                      gap: 9,
                    }}
                  >
                    <div
                      style={{
                        padding: '9px 12px',
                        borderRadius: 14,
                        background: 'rgba(255,255,255,0.07)',
                        border: '1px solid rgba(255,255,255,0.14)',
                      }}
                    >
                      <div
                        style={{
                          fontFamily: FONT_MONO,
                          fontSize: 10.5,
                          fontWeight: 700,
                          color: MOLTEN_STAGE.textMuted,
                          letterSpacing: '0.06em',
                        }}
                      >
                        SMART QR PAYLOAD
                      </div>
                      <div
                        style={{
                          fontFamily: FONT_MONO,
                          fontSize: 13.5,
                          fontWeight: 800,
                          color: MOLTEN_STAGE.steelCyan,
                          marginTop: 3,
                          whiteSpace: 'nowrap',
                          overflow: 'hidden',
                          textOverflow: 'ellipsis',
                        }}
                      >
                        FERRODROP1:&#123;&quot;pin&quot;:&quot;4829&quot;,&quot;ble&quot;:true&#125;
                      </div>
                    </div>

                    <div
                      style={{
                        padding: '8px 12px',
                        borderRadius: 14,
                        background: 'rgba(255, 107, 53, 0.16)',
                        border: '1px solid rgba(255, 107, 53, 0.45)',
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: 'space-between',
                      }}
                    >
                      <span
                        style={{
                          fontFamily: FONT_MONO,
                          fontSize: 14.5,
                          fontWeight: 800,
                          color: '#FED7AA',
                        }}
                      >
                        Tunnel PIN 4829
                      </span>
                      <ShieldCheckIcon
                        size={17}
                        color={MOLTEN_STAGE.moltenOrange}
                      />
                    </div>

                    <div
                      style={{
                        fontFamily: FONT_MONO,
                        fontSize: 12,
                        color: '#CBD5E1',
                      }}
                    >
                      3 file siap • 148 MB • iPhone / PC
                    </div>
                  </div>
                </div>

                {/* Compact Automatic Transition Indicator (Dekat BLE -> Hotspot vs Jauh -> Tunnel) */}
                <div
                  style={{
                    display: 'flex',
                    flexDirection: 'column',
                    gap: 6,
                  }}
                >
                  <div
                    style={{
                      padding: '8px 12px',
                      borderRadius: 12,
                      background:
                        routeSwitchP < 0.5
                          ? 'rgba(16, 185, 129, 0.18)'
                          : 'rgba(255,255,255,0.05)',
                      border: `1px solid ${
                        routeSwitchP < 0.5
                          ? 'rgba(16, 185, 129, 0.55)'
                          : 'rgba(255,255,255,0.12)'
                      }`,
                      display: 'flex',
                      alignItems: 'center',
                      justifyContent: 'space-between',
                      gap: 8,
                    }}
                  >
                    <div style={{display: 'flex', alignItems: 'center', gap: 7}}>
                      <BluetoothIcon
                        size={14}
                        color={
                          routeSwitchP < 0.5
                            ? '#6EE7B7'
                            : MOLTEN_STAGE.steelCyan
                        }
                      />
                      <span
                        style={{
                          fontFamily: FONT_MONO,
                          fontSize: 12.5,
                          fontWeight: 700,
                          color: routeSwitchP < 0.5 ? '#ECFDF5' : '#CBD5E1',
                        }}
                      >
                        Deteksi BLE Dekat → Auto Hotspot 0 Kuota
                      </span>
                    </div>
                    <span
                      style={{
                        fontFamily: FONT_MONO,
                        fontSize: 11,
                        fontWeight: 800,
                        color: routeSwitchP < 0.5 ? '#6EE7B7' : '#94A3B8',
                      }}
                    >
                      DEKAT
                    </span>
                  </div>

                  <div
                    style={{
                      padding: '8px 12px',
                      borderRadius: 12,
                      background:
                        routeSwitchP >= 0.5
                          ? 'rgba(168, 85, 247, 0.20)'
                          : 'rgba(255,255,255,0.05)',
                      border: `1px solid ${
                        routeSwitchP >= 0.5
                          ? 'rgba(168, 85, 247, 0.55)'
                          : 'rgba(255,255,255,0.12)'
                      }`,
                      display: 'flex',
                      alignItems: 'center',
                      justifyContent: 'space-between',
                      gap: 8,
                    }}
                  >
                    <div style={{display: 'flex', alignItems: 'center', gap: 7}}>
                      <GlobeIcon
                        size={14}
                        color={
                          routeSwitchP >= 0.5
                            ? '#D8B4FE'
                            : MOLTEN_STAGE.textMuted
                        }
                      />
                      <span
                        style={{
                          fontFamily: FONT_MONO,
                          fontSize: 12.5,
                          fontWeight: 700,
                          color: routeSwitchP >= 0.5 ? '#FAF5FF' : '#CBD5E1',
                        }}
                      >
                        Jauh → Tunnel Internet
                      </span>
                    </div>
                    <span
                      style={{
                        fontFamily: FONT_MONO,
                        fontSize: 11,
                        fontWeight: 800,
                        color: routeSwitchP >= 0.5 ? '#D8B4FE' : '#94A3B8',
                      }}
                    >
                      REMOTE
                    </span>
                  </div>
                </div>

                {/* Transfer Counters Strip */}
                <div
                  style={{
                    padding: '10px 14px',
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
                  <span>Terkirim: 12 file</span>
                  <span style={{color: '#6EE7B7', fontWeight: 700}}>
                    Diterima: 5 file
                  </span>
                  <span style={{color: MOLTEN_STAGE.steelCyan, fontWeight: 700}}>
                    Drag &amp; Drop Web
                  </span>
                </div>
              </div>

              {/* Perangkat Terdekat Radar (_ferrodrop._tcp.) Card */}
              <div
                style={{
                  padding: '18px 18px',
                  borderRadius: 21,
                  background: MOLTEN_SURFACE.cardBg,
                  border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
                  display: 'flex',
                  flexDirection: 'column',
                  gap: 13,
                }}
              >
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    gap: 8,
                  }}
                >
                  <div style={{display: 'flex', alignItems: 'center', gap: 9}}>
                    <span
                      style={{
                        width: 9,
                        height: 9,
                        borderRadius: '50%',
                        background: MOLTEN_STAGE.steelCyan,
                        opacity: radarPulse,
                        boxShadow: `0 0 12px ${MOLTEN_STAGE.steelCyan}`,
                        flexShrink: 0,
                      }}
                    />
                    <span style={{fontSize: 17, fontWeight: 800}}>
                      Perangkat Terdekat Radar
                    </span>
                  </div>
                  <span
                    style={{
                      fontFamily: FONT_MONO,
                      fontSize: 11.5,
                      fontWeight: 700,
                      padding: '4px 9px',
                      borderRadius: 999,
                      background: 'rgba(56, 189, 248, 0.14)',
                      border: '1px solid rgba(56, 189, 248, 0.36)',
                      color: MOLTEN_STAGE.steelCyan,
                      whiteSpace: 'nowrap',
                    }}
                  >
                    _ferrodrop._tcp.
                  </span>
                </div>

                {/* Cross-Platform Chips */}
                <div style={{display: 'flex', flexWrap: 'wrap', gap: 7}}>
                  {RADAR_PLATFORMS.map((plat) => (
                    <div
                      key={plat.label}
                      style={{
                        padding: '5px 11px',
                        borderRadius: 999,
                        background: 'rgba(255,255,255,0.08)',
                        border: `1px solid ${plat.color}55`,
                        display: 'flex',
                        alignItems: 'center',
                        gap: 6,
                        fontSize: 12.5,
                        fontWeight: 700,
                        color: '#F8FAFC',
                        whiteSpace: 'nowrap',
                      }}
                    >
                      <span
                        style={{
                          width: 6.5,
                          height: 6.5,
                          borderRadius: '50%',
                          background: plat.color,
                        }}
                      />
                      <span>{plat.label}</span>
                    </div>
                  ))}
                </div>

                <div style={{display: 'flex', gap: 9}}>
                  {NEARBY_PEERS.map((peer) => (
                    <div
                      key={peer.name}
                      style={{
                        flex: 1,
                        padding: '9px 11px',
                        borderRadius: 14,
                        background: 'rgba(255,255,255,0.06)',
                        border: '1px solid rgba(255,255,255,0.12)',
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: 'space-between',
                        gap: 8,
                        minWidth: 0,
                      }}
                    >
                      <div style={{minWidth: 0}}>
                        <div
                          style={{
                            fontSize: 13.5,
                            fontWeight: 700,
                            color: '#F8FAFC',
                            whiteSpace: 'nowrap',
                            overflow: 'hidden',
                            textOverflow: 'ellipsis',
                          }}
                        >
                          {peer.name}
                        </div>
                        <div
                          style={{
                            fontFamily: FONT_MONO,
                            fontSize: 11,
                            color: MOLTEN_STAGE.textMuted,
                            marginTop: 2,
                          }}
                        >
                          {peer.endpoint}
                        </div>
                      </div>
                      <span
                        style={{
                          fontFamily: FONT_MONO,
                          fontSize: 10.5,
                          fontWeight: 800,
                          padding: '3px 7px',
                          borderRadius: 999,
                          background: `${peer.badgeColor}24`,
                          color: peer.badgeColor,
                          flexShrink: 0,
                        }}
                      >
                        {peer.badge}
                      </span>
                    </div>
                  ))}
                </div>
              </div>

              {/* Compact Bottom Row: Private Vault (XChaCha20) & Cloud & SFTP (SSH • WebDAV) */}
              <div style={{display: 'flex', gap: 12}}>
                <div
                  style={{
                    flex: 1,
                    padding: '20px 18px',
                    borderRadius: 20,
                    background: MOLTEN_SURFACE.cardBg,
                    border: `1.5px solid ${
                      securityFocus >= 0.5
                        ? MOLTEN_STAGE.moltenOrange
                        : MOLTEN_SURFACE.cardBorder
                    }`,
                    boxShadow:
                      securityFocus >= 0.5
                        ? '0 0 22px rgba(255,107,53,0.22)'
                        : 'none',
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
                    <div
                      style={{
                        width: 38,
                        height: 38,
                        borderRadius: 11,
                        background: 'rgba(255, 107, 53, 0.20)',
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: 'center',
                      }}
                    >
                      <LockIcon size={20} color={MOLTEN_STAGE.moltenOrange} />
                    </div>
                    <span
                      style={{
                        fontFamily: FONT_MONO,
                        fontSize: 11.5,
                        fontWeight: 800,
                        padding: '4px 9px',
                        borderRadius: 999,
                        background: 'rgba(255, 107, 53, 0.18)',
                        color: MOLTEN_STAGE.moltenOrangeSoft,
                      }}
                    >
                      XChaCha20
                    </span>
                  </div>
                  <div style={{fontSize: 18, fontWeight: 800}}>
                    Private Vault
                  </div>
                  <div
                    style={{
                      fontFamily: FONT_MONO,
                      fontSize: 12,
                      fontWeight: 600,
                      color: MOLTEN_STAGE.textSecondary,
                    }}
                  >
                    Biometric Lock • Argon2id
                  </div>
                  <div
                    style={{
                      fontSize: 12,
                      color: MOLTEN_STAGE.textMuted,
                    }}
                  >
                    Brankas enkripsi lokal aman
                  </div>
                </div>

                <div
                  style={{
                    flex: 1,
                    padding: '20px 18px',
                    borderRadius: 20,
                    background: MOLTEN_SURFACE.cardBg,
                    border: `1.5px solid ${
                      securityFocus >= 0.5
                        ? MOLTEN_STAGE.steelCyan
                        : MOLTEN_SURFACE.cardBorder
                    }`,
                    boxShadow:
                      securityFocus >= 0.5
                        ? '0 0 22px rgba(56,189,248,0.22)'
                        : 'none',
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
                    <div
                      style={{
                        width: 38,
                        height: 38,
                        borderRadius: 11,
                        background: 'rgba(56, 189, 248, 0.20)',
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: 'center',
                      }}
                    >
                      <CloudIcon size={20} color={MOLTEN_STAGE.steelCyan} />
                    </div>
                    <span
                      style={{
                        fontFamily: FONT_MONO,
                        fontSize: 11.5,
                        fontWeight: 800,
                        padding: '4px 9px',
                        borderRadius: 999,
                        background: 'rgba(56, 189, 248, 0.18)',
                        color: MOLTEN_STAGE.steelCyan,
                      }}
                    >
                      SSH • WebDAV
                    </span>
                  </div>
                  <div style={{fontSize: 18, fontWeight: 800}}>
                    Cloud &amp; SFTP
                  </div>
                  <div
                    style={{
                      fontFamily: FONT_MONO,
                      fontSize: 12,
                      fontWeight: 600,
                      color: MOLTEN_STAGE.textSecondary,
                    }}
                  >
                    Remote SFTP • WebDAV Mount
                  </div>
                  <div
                    style={{
                      fontSize: 12,
                      color: MOLTEN_STAGE.textMuted,
                    }}
                  >
                    Akses server &amp; cloud langsung
                  </div>
                </div>
              </div>
            </div>
          </div>
        </PhoneFrame>
      </div>
    </SceneEnvelope>
  );
};
