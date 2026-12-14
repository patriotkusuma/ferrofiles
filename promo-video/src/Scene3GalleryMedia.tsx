import React from 'react';
import {interpolate, useCurrentFrame, useVideoConfig} from 'remotion';
import {APP_THEMES, FONT_MONO, FONT_SANS, MOLTEN_STAGE} from './theme';
import {
  CheckCircleIcon,
  PauseIcon,
  PipIcon,
  PlayIcon,
  ZoomInIcon,
} from './components/Icons';
import {
  EASE_IN_OUT,
  EASE_OUT,
  reveal,
  SceneEnvelope,
} from './components/Motion';
import {PhoneFrame, PhoneSurfaceStyle} from './components/PhoneShell';
import {SceneCaption} from './components/SceneCaption';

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

const SMART_ALBUMS = [
  {name: 'All Timeline', count: '1,482', active: true},
  {name: 'Camera', count: '642', active: false},
  {name: 'Downloads', count: '518', active: false},
  {name: 'Screenshots', count: '322', active: false},
];

const MEDIA_TILES = [
  {
    id: 'm1',
    bg: 'linear-gradient(145deg, #FF6B35 0%, #7C2D12 52%, #0F172A 100%)',
    duration: '00:42',
    badge: '4K',
    selected: true,
  },
  {
    id: 'm2',
    bg: 'linear-gradient(155deg, #38BDF8 0%, #0369A1 55%, #0B101B 100%)',
    duration: null,
    badge: 'RAW',
    selected: true,
  },
  {
    id: 'm3',
    bg: 'linear-gradient(140deg, #A855F7 0%, #4338CA 58%, #090D16 100%)',
    duration: '01:18',
    badge: 'HDR',
    selected: false,
  },
  {
    id: 'm4',
    bg: 'linear-gradient(160deg, #10B981 0%, #0F766E 55%, #0F172A 100%)',
    duration: null,
    badge: null,
    selected: false,
  },
  {
    id: 'm5',
    bg: 'linear-gradient(145deg, #F59E0B 0%, #B45309 55%, #1E1B4B 100%)',
    duration: '00:19',
    badge: '60fps',
    selected: false,
  },
  {
    id: 'm6',
    bg: 'linear-gradient(150deg, #EC4899 0%, #831843 58%, #0B101B 100%)',
    duration: null,
    badge: null,
    selected: false,
  },
  {
    id: 'm7',
    bg: 'linear-gradient(135deg, #06B6D4 0%, #1D4ED8 60%, #090D16 100%)',
    duration: null,
    badge: null,
    selected: false,
  },
  {
    id: 'm8',
    bg: 'linear-gradient(145deg, #F97316 0%, #DC2626 55%, #111827 100%)',
    duration: '02:05',
    badge: '4K',
    selected: false,
  },
  {
    id: 'm9',
    bg: 'linear-gradient(150deg, #14B8A6 0%, #065F46 58%, #0B101B 100%)',
    duration: null,
    badge: null,
    selected: false,
  },
  {
    id: 'm10',
    bg: 'linear-gradient(145deg, #6366F1 0%, #312E81 58%, #0B101B 100%)',
    duration: null,
    badge: 'RAW',
    selected: false,
  },
  {
    id: 'm11',
    bg: 'linear-gradient(155deg, #FB7185 0%, #9F1239 58%, #0B101B 100%)',
    duration: '00:54',
    badge: '4K',
    selected: false,
  },
  {
    id: 'm12',
    bg: 'linear-gradient(140deg, #38BDF8 0%, #0F766E 58%, #0B101B 100%)',
    duration: null,
    badge: null,
    selected: false,
  },
];

export const Scene3GalleryMedia: React.FC = () => {
  const frame = useCurrentFrame();
  const {durationInFrames} = useVideoConfig();
  const phoneEnter = reveal(frame, 2, 18, EASE_OUT);

  // Proportional timing aligned with VO_3 (248 frames total, VO starts local 12):
  // 0..22% Gallery scroll -> 17..100% Media3 PiP HUD (Upper Half)
  // Lower Overlay Slot:
  // -> 22..58% Full-Res Image Pinch-to-Zoom (Sunset_RAW.dng, 1.0x -> 3.2x)
  // -> 58..100% Built-in PDF Reader + Zoom (1.0x -> 2.2x)
  const scrollEnd = Math.round(durationInFrames * 0.22);
  const hudStart = Math.round(durationInFrames * 0.17);
  const imgZoomStart = Math.round(durationInFrames * 0.22);
  const pdfStart = Math.round(durationInFrames * 0.58);

  const gridScrollY = interpolate(frame, [6, scrollEnd], [0, -86], {
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
    easing: EASE_IN_OUT,
  });

  const mediaHudP = reveal(frame, hudStart, 18, EASE_OUT);

  // Card 3A: Full-Res Image Pinch-to-Zoom (22%..58%)
  const imgEnter = reveal(frame, imgZoomStart, 15, EASE_OUT);
  const imgExit = interpolate(frame, [pdfStart - 12, pdfStart], [1, 0], {
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
    easing: EASE_IN_OUT,
  });
  const imgCardP = imgEnter * imgExit;

  const imgZoomT = interpolate(
    frame,
    [imgZoomStart + 8, imgZoomStart + 52],
    [0, 1],
    {
      extrapolateLeft: 'clamp',
      extrapolateRight: 'clamp',
      easing: EASE_IN_OUT,
    }
  );
  const imgZoom = 1.0 + imgZoomT * 2.2; // 1.0x -> 3.2x
  const imgZoomLabel = `${imgZoom.toFixed(1)}x • Reset`;
  const imgPanX = interpolate(imgZoomT, [0, 1], [0, -10]);
  const imgPanY = interpolate(imgZoomT, [0, 1], [0, -6]);
  const pinchRingOpacity = interpolate(
    imgZoomT,
    [0, 0.15, 0.8, 1],
    [0, 0.85, 0.85, 0.25],
    {extrapolateLeft: 'clamp', extrapolateRight: 'clamp'}
  );

  // Card 3B: Built-in PDF Reader + Zoom (58%..100%)
  const pdfCardP = reveal(frame, pdfStart, 15, EASE_OUT);

  // Smooth zoom 1.0x -> 2.2x inside Built-in PdfRenderer preview
  const pdfZoomT = interpolate(frame, [pdfStart + 6, pdfStart + 38], [0, 1], {
    extrapolateLeft: 'clamp',
    extrapolateRight: 'clamp',
    easing: EASE_IN_OUT,
  });
  const pdfZoom = 1.0 + pdfZoomT * 1.2;
  const pdfZoomLabel = `${pdfZoom.toFixed(1)}x`;
  const pdfPanY = interpolate(pdfZoomT, [0, 1], [0, -96]);

  // Scrubber progress across Media3 playback (00:12 -> 00:36)
  const playFraction = interpolate(
    frame,
    [hudStart, durationInFrames - 6],
    [0.29, 0.86],
    {
      extrapolateLeft: 'clamp',
      extrapolateRight: 'clamp',
    }
  );
  const secVal = Math.round(playFraction * 42);
  const timeText = `00:${secVal.toString().padStart(2, '0')} / 00:42`;

  // Subtle video zoom inside Media3 canvas
  const videoZoom = interpolate(
    frame,
    [hudStart, durationInFrames],
    [1.0, 1.09],
    {
      extrapolateLeft: 'clamp',
      extrapolateRight: 'clamp',
    }
  );

  return (
    <SceneEnvelope
      durationInFrames={durationInFrames}
      fadeInFrames={14}
      fadeOutFrames={14}
    >
      <SceneCaption
        kicker="02 • GALLERY, ZOOM & PDF"
        headline="Galeri, Zoom & PDF"
        subline="Full-Res Pinch Zoom 5x • Media3 PiP • Preview PDF Tanpa App Lain"
        accentColor={MOLTEN_STAGE.steelCyan}
      />

      <div
        style={{
          position: 'absolute',
          top: 344,
          left: '50%',
          transform: `translateX(-50%) translateY(${(1 - phoneEnter) * 44}px)`,
          opacity: phoneEnter,
        }}
      >
        <PhoneFrame surface={MOLTEN_SURFACE} activeNav="gallery">
          {/* LAYER 1: Gallery & Smart Albums */}
          <div
            style={{
              padding: '6px 18px 120px',
              height: '100%',
              display: 'flex',
              flexDirection: 'column',
              gap: 12,
              opacity: 1 - mediaHudP * 0.85,
              transform: `scale(${1 - mediaHudP * 0.03})`,
            }}
          >
            {/* Gallery Header */}
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                padding: '0 4px',
              }}
            >
              <span style={{fontSize: 22, fontWeight: 800}}>
                Gallery &amp; Albums
              </span>
              <span
                style={{
                  fontFamily: FONT_MONO,
                  fontSize: 13.5,
                  fontWeight: 700,
                  padding: '5px 12px',
                  borderRadius: 999,
                  background: MOLTEN_SURFACE.cardBg,
                  border: `1px solid ${MOLTEN_SURFACE.cardBorder}`,
                  color: MOLTEN_STAGE.steelCyan,
                }}
              >
                3 Cols • Timeline
              </span>
            </div>

            {/* Smart Albums Strip */}
            <div
              style={{
                display: 'flex',
                gap: 9,
                overflow: 'hidden',
              }}
            >
              {SMART_ALBUMS.map((album) => (
                <div
                  key={album.name}
                  style={{
                    padding: '9px 14px',
                    borderRadius: 16,
                    background: album.active
                      ? 'rgba(255, 107, 53, 0.24)'
                      : MOLTEN_SURFACE.cardBg,
                    border: `1px solid ${
                      album.active
                        ? MOLTEN_STAGE.moltenOrange
                        : MOLTEN_SURFACE.cardBorder
                    }`,
                    display: 'flex',
                    alignItems: 'center',
                    gap: 8,
                    whiteSpace: 'nowrap',
                    flexShrink: 0,
                  }}
                >
                  <span
                    style={{
                      fontSize: 14.5,
                      fontWeight: 700,
                      color: album.active ? '#FFFFFF' : '#CBD5E1',
                    }}
                  >
                    {album.name}
                  </span>
                  <span
                    style={{
                      fontFamily: FONT_MONO,
                      fontSize: 12.5,
                      color: album.active
                        ? '#FFE4D6'
                        : MOLTEN_STAGE.textMuted,
                    }}
                  >
                    {album.count}
                  </span>
                </div>
              ))}
            </div>

            {/* Date Header */}
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                padding: '2px 4px',
              }}
            >
              <span style={{fontSize: 17, fontWeight: 700, color: '#F8FAFC'}}>
                Today • 13 Dec 2026
              </span>
              <span
                style={{
                  fontFamily: FONT_MONO,
                  fontSize: 13,
                  color: MOLTEN_STAGE.textMuted,
                }}
              >
                Coil3 Fast Thumb
              </span>
            </div>

            {/* 3-Column Media Grid */}
            <div style={{flex: 1, overflow: 'hidden', position: 'relative'}}>
              <div
                style={{
                  display: 'grid',
                  gridTemplateColumns: 'repeat(3, 1fr)',
                  gap: 10,
                  transform: `translateY(${gridScrollY}px)`,
                }}
              >
                {MEDIA_TILES.map((tile) => (
                  <div
                    key={tile.id}
                    style={{
                      aspectRatio: '1 / 1.08',
                      borderRadius: 18,
                      background: tile.bg,
                      position: 'relative',
                      overflow: 'hidden',
                      border: tile.selected
                        ? `2.5px solid ${MOLTEN_STAGE.moltenOrange}`
                        : '1px solid rgba(255,255,255,0.14)',
                    }}
                  >
                    {/* Stylized mountain/horizon graphic inside tile */}
                    <svg
                      viewBox="0 0 100 100"
                      preserveAspectRatio="none"
                      style={{
                        position: 'absolute',
                        inset: 0,
                        width: '100%',
                        height: '100%',
                        opacity: 0.42,
                      }}
                    >
                      <circle cx="72" cy="28" r="14" fill="rgba(255,255,255,0.55)" />
                      <path
                        d="M0 100 L0 68 L28 45 L56 72 L78 52 L100 74 L100 100 Z"
                        fill="rgba(11,16,27,0.72)"
                      />
                    </svg>

                    {tile.selected && (
                      <div
                        style={{
                          position: 'absolute',
                          top: 8,
                          left: 8,
                        }}
                      >
                        <CheckCircleIcon
                          size={22}
                          color={MOLTEN_STAGE.moltenOrange}
                        />
                      </div>
                    )}

                    {tile.badge && (
                      <div
                        style={{
                          position: 'absolute',
                          top: 8,
                          right: 8,
                          padding: '3px 7px',
                          borderRadius: 8,
                          background: 'rgba(11,16,27,0.72)',
                          fontFamily: FONT_MONO,
                          fontSize: 11.5,
                          fontWeight: 700,
                          color: '#F8FAFC',
                        }}
                      >
                        {tile.badge}
                      </div>
                    )}

                    {tile.duration && (
                      <div
                        style={{
                          position: 'absolute',
                          bottom: 8,
                          right: 8,
                          padding: '3px 8px',
                          borderRadius: 999,
                          background: 'rgba(11,16,27,0.78)',
                          display: 'flex',
                          alignItems: 'center',
                          gap: 4,
                          fontFamily: FONT_MONO,
                          fontSize: 12,
                          fontWeight: 600,
                          color: '#FFFFFF',
                        }}
                      >
                        <PlayIcon size={11} color="#FFFFFF" />
                        <span>{tile.duration}</span>
                      </div>
                    )}
                  </div>
                ))}
              </div>
            </div>
          </div>

          {/* LAYER 2: Unified Media3 Viewer HUD Overlay */}
          {mediaHudP > 0.01 && (
            <div
              style={{
                position: 'absolute',
                inset: 0,
                background: 'rgba(7, 10, 18, 0.94)',
                opacity: mediaHudP,
                transform: `scale(${0.96 + mediaHudP * 0.04})`,
                display: 'flex',
                flexDirection: 'column',
                padding: '12px 18px 110px',
                zIndex: 18,
              }}
            >
              {/* Media3 Video Surface (Upper Half — remains cleanly visible above Image Zoom / PDF!) */}
              <div
                style={{
                  flexShrink: 0,
                  borderRadius: 26,
                  overflow: 'hidden',
                  border: '1px solid rgba(255,255,255,0.18)',
                  background: '#080C15',
                  display: 'flex',
                  flexDirection: 'column',
                }}
              >
                {/* Media3 Top HUD */}
                <div
                  style={{
                    padding: '12px 16px',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    background:
                      'linear-gradient(180deg, rgba(11,16,27,0.92), rgba(11,16,27,0.60))',
                  }}
                >
                  <div style={{display: 'flex', flexDirection: 'column'}}>
                    <span
                      style={{
                        fontSize: 17,
                        fontWeight: 700,
                        color: '#F8FAFC',
                      }}
                    >
                      Sunset_Drone_4K.mp4
                    </span>
                    <span
                      style={{
                        fontFamily: FONT_MONO,
                        fontSize: 12.5,
                        color: MOLTEN_STAGE.steelCyan,
                      }}
                    >
                      Media3 ExoPlayer • 4K HDR 60fps
                    </span>
                  </div>

                  <div style={{display: 'flex', alignItems: 'center', gap: 8}}>
                    <div
                      style={{
                        padding: '5px 10px',
                        borderRadius: 10,
                        background: 'rgba(255,255,255,0.12)',
                        fontFamily: FONT_MONO,
                        fontSize: 13,
                        fontWeight: 700,
                      }}
                    >
                      1.0x
                    </div>
                    <div
                      style={{
                        padding: '5px 10px',
                        borderRadius: 10,
                        background: 'rgba(255,255,255,0.12)',
                        fontFamily: FONT_MONO,
                        fontSize: 13,
                        fontWeight: 700,
                      }}
                    >
                      CC
                    </div>
                    <div
                      style={{
                        padding: '5px 11px',
                        borderRadius: 10,
                        background: 'rgba(56, 189, 248, 0.22)',
                        border: `1px solid ${MOLTEN_STAGE.steelCyan}`,
                        display: 'flex',
                        alignItems: 'center',
                        gap: 5,
                        fontFamily: FONT_MONO,
                        fontSize: 13,
                        fontWeight: 700,
                        color: MOLTEN_STAGE.steelCyan,
                      }}
                    >
                      <PipIcon size={15} color={MOLTEN_STAGE.steelCyan} />
                      <span>PiP</span>
                    </div>
                  </div>
                </div>

                {/* Cinematic 16:9 / 16:10 Playback Canvas */}
                <div
                  style={{
                    height: 360,
                    position: 'relative',
                    overflow: 'hidden',
                    background:
                      'linear-gradient(155deg, #1E3A8A 0%, #FF6B35 48%, #0F172A 100%)',
                  }}
                >
                  <div
                    style={{
                      position: 'absolute',
                      inset: 0,
                      transform: `scale(${videoZoom})`,
                    }}
                  >
                    <svg
                      viewBox="0 0 600 320"
                      preserveAspectRatio="none"
                      style={{width: '100%', height: '100%'}}
                    >
                      <defs>
                        <linearGradient id="sky" x1="0" y1="0" x2="0" y2="1">
                          <stop offset="0%" stopColor="#0F172A" />
                          <stop offset="52%" stopColor="#FF6B35" />
                          <stop offset="100%" stopColor="#F59E0B" />
                        </linearGradient>
                      </defs>
                      <rect width="600" height="320" fill="url(#sky)" />
                      <circle
                        cx="320"
                        cy="155"
                        r="48"
                        fill="#FFF7ED"
                        opacity="0.88"
                      />
                      <path
                        d="M0 320 L0 215 L145 155 L260 225 L395 162 L515 215 L600 185 L600 320 Z"
                        fill="#090D16"
                      />
                      <path
                        d="M0 320 L0 245 L180 210 L360 250 L600 220 L600 320 Z"
                        fill="#111827"
                        opacity="0.85"
                      />
                    </svg>
                  </div>

                  {/* Gesture Swipe Indicator Pills */}
                  <div
                    style={{
                      position: 'absolute',
                      left: 16,
                      top: 16,
                      padding: '6px 12px',
                      borderRadius: 999,
                      background: 'rgba(11,16,27,0.72)',
                      border: '1px solid rgba(255,255,255,0.18)',
                      fontFamily: FONT_MONO,
                      fontSize: 12.5,
                      fontWeight: 600,
                      color: '#F8FAFC',
                    }}
                  >
                    ↕ Brightness 82%
                  </div>

                  <div
                    style={{
                      position: 'absolute',
                      right: 16,
                      top: 16,
                      padding: '6px 12px',
                      borderRadius: 999,
                      background: 'rgba(11,16,27,0.72)',
                      border: '1px solid rgba(255,255,255,0.18)',
                      fontFamily: FONT_MONO,
                      fontSize: 12.5,
                      fontWeight: 600,
                      color: '#F8FAFC',
                    }}
                  >
                    ← Swipe Media →
                  </div>
                </div>

                {/* Scrubber & Playback Controls */}
                <div
                  style={{
                    padding: '14px 18px 16px',
                    background: 'rgba(15, 21, 36, 0.96)',
                    display: 'flex',
                    flexDirection: 'column',
                    gap: 10,
                  }}
                >
                  <div
                    style={{
                      display: 'flex',
                      alignItems: 'center',
                      gap: 12,
                    }}
                  >
                    <div
                      style={{
                        width: 34,
                        height: 34,
                        borderRadius: '50%',
                        background: MOLTEN_STAGE.moltenOrange,
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: 'center',
                      }}
                    >
                      <PauseIcon size={16} color="#FFFFFF" />
                    </div>

                    {/* Scrubber Track */}
                    <div
                      style={{
                        flex: 1,
                        height: 7,
                        borderRadius: 999,
                        background: 'rgba(255,255,255,0.16)',
                        position: 'relative',
                      }}
                    >
                      <div
                        style={{
                          width: `${playFraction * 100}%`,
                          height: '100%',
                          borderRadius: 999,
                          background: `linear-gradient(90deg, ${MOLTEN_STAGE.moltenOrange}, ${MOLTEN_STAGE.steelCyan})`,
                        }}
                      />
                      <div
                        style={{
                          position: 'absolute',
                          left: `${playFraction * 100}%`,
                          top: '50%',
                          width: 16,
                          height: 16,
                          borderRadius: '50%',
                          background: '#FFFFFF',
                          border: `3px solid ${MOLTEN_STAGE.moltenOrange}`,
                          transform: 'translate(-50%, -50%)',
                        }}
                      />
                    </div>

                    <span
                      style={{
                        fontFamily: FONT_MONO,
                        fontSize: 13.5,
                        fontWeight: 700,
                        color: '#CBD5E1',
                        whiteSpace: 'nowrap',
                      }}
                    >
                      {timeText}
                    </span>
                  </div>

                  {/* Compact Media3 Quick HUD Actions */}
                  <div
                    style={{
                      display: 'flex',
                      alignItems: 'center',
                      justifyContent: 'space-between',
                      paddingTop: 6,
                      borderTop: '1px solid rgba(255,255,255,0.08)',
                      fontFamily: FONT_MONO,
                      fontSize: 12.5,
                      color: '#94A3B8',
                    }}
                  >
                    <span>« 10s • 10s »</span>
                    <span style={{color: MOLTEN_STAGE.steelCyan}}>
                      🔊 Vol 78% • Sub .SRT
                    </span>
                    <span>HW Decode</span>
                  </div>
                </div>
              </div>

              {/* Lower Overlay Slot: Full-Res Image Zoom (22%..58%) -> Built-in PDF Reader (58%..100%) */}
              <div
                style={{
                  position: 'relative',
                  flex: 1,
                  minHeight: 0,
                  marginTop: 18,
                }}
              >
                {/* LAYER 3A: Full-Res Image Pinch-to-Zoom Card (Sunset_RAW.dng) */}
                {imgCardP > 0.01 && (
                  <div
                    style={{
                      position: 'absolute',
                      inset: 0,
                      opacity: imgCardP,
                      transform: `translateY(${
                        (1 - imgEnter) * 28 + (1 - imgExit) * -12
                      }px) scale(${0.96 + imgCardP * 0.04})`,
                      padding: '16px 18px 18px',
                      borderRadius: 28,
                      background:
                        'linear-gradient(160deg, rgba(22,30,49,0.98) 0%, rgba(15,21,36,0.98) 100%)',
                      border: '1.5px solid rgba(255, 107, 53, 0.44)',
                      boxShadow: '0 24px 56px rgba(0,0,0,0.65)',
                      display: 'flex',
                      flexDirection: 'column',
                      gap: 12,
                    }}
                  >
                    {/* Card Header */}
                    <div
                      style={{
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: 'space-between',
                        gap: 10,
                        flexShrink: 0,
                      }}
                    >
                      <div
                        style={{
                          display: 'flex',
                          alignItems: 'center',
                          gap: 12,
                          minWidth: 0,
                        }}
                      >
                        <div
                          style={{
                            width: 42,
                            height: 42,
                            borderRadius: 13,
                            background: 'rgba(255, 107, 53, 0.20)',
                            border: '1px solid rgba(255, 107, 53, 0.52)',
                            display: 'flex',
                            alignItems: 'center',
                            justifyContent: 'center',
                            flexShrink: 0,
                          }}
                        >
                          <ZoomInIcon size={21} color={MOLTEN_STAGE.moltenOrange} />
                        </div>
                        <div style={{minWidth: 0}}>
                          <div
                            style={{
                              fontFamily: FONT_SANS,
                              fontSize: 18,
                              fontWeight: 800,
                              color: '#F8FAFC',
                              whiteSpace: 'nowrap',
                              overflow: 'hidden',
                              textOverflow: 'ellipsis',
                            }}
                          >
                            Sunset_RAW.dng
                          </div>
                          <div
                            style={{
                              fontSize: 13.5,
                              fontWeight: 600,
                              color: MOLTEN_STAGE.moltenOrangeSoft,
                              marginTop: 2,
                            }}
                          >
                            Full-Res Bitmap • Coil3 Precision.EXACT
                          </div>
                        </div>
                      </div>

                      <span
                        style={{
                          fontFamily: FONT_MONO,
                          fontSize: 12.5,
                          fontWeight: 800,
                          padding: '6px 12px',
                          borderRadius: 999,
                          background: 'rgba(56, 189, 248, 0.16)',
                          border: '1px solid rgba(56, 189, 248, 0.44)',
                          color: MOLTEN_STAGE.steelCyan,
                          whiteSpace: 'nowrap',
                          flexShrink: 0,
                        }}
                      >
                        Pinch &amp; Pan • 1x–5x
                      </span>
                    </div>

                    {/* Full-Res Image Zoom Viewport (1.0x -> 3.2x) */}
                    <div
                      style={{
                        flex: 1,
                        minHeight: 0,
                        position: 'relative',
                        borderRadius: 20,
                        overflow: 'hidden',
                        background: '#090D16',
                        border: '1px solid rgba(255,255,255,0.14)',
                      }}
                    >
                      <div
                        style={{
                          position: 'absolute',
                          inset: 0,
                          transform: `translate(${imgPanX}px, ${imgPanY}px) scale(${imgZoom})`,
                          transformOrigin: '54% 55%',
                        }}
                      >
                        <svg
                          viewBox="0 0 640 360"
                          preserveAspectRatio="xMidYMid slice"
                          style={{width: '100%', height: '100%', display: 'block'}}
                        >
                          <defs>
                            <linearGradient id="rawSky" x1="0" y1="0" x2="0" y2="1">
                              <stop offset="0%" stopColor="#0B1022" />
                              <stop offset="45%" stopColor="#2E1065" />
                              <stop offset="80%" stopColor="#C2410C" />
                              <stop offset="100%" stopColor="#F59E0B" />
                            </linearGradient>
                            <linearGradient id="rawSea" x1="0" y1="0" x2="0" y2="1">
                              <stop offset="0%" stopColor="#9A3412" />
                              <stop offset="30%" stopColor="#1E293B" />
                              <stop offset="100%" stopColor="#070B14" />
                            </linearGradient>
                            <radialGradient id="sunGlow" cx="54%" cy="49%" r="28%">
                              <stop offset="0%" stopColor="#FFFBEB" stopOpacity="0.95" />
                              <stop offset="40%" stopColor="#FDBA74" stopOpacity="0.48" />
                              <stop offset="100%" stopColor="#EA580C" stopOpacity="0" />
                            </radialGradient>
                          </defs>

                          {/* Sky & Sunset Glow */}
                          <rect width="640" height="196" fill="url(#rawSky)" />
                          <rect width="640" height="196" fill="url(#sunGlow)" />
                          <circle cx="346" cy="176" r="18" fill="#FFFBEB" />

                          {/* Crisp Distant Ridges */}
                          <path
                            d="M0 196 L0 158 L88 128 L184 164 L274 124 L378 166 L488 132 L585 162 L640 144 L640 196 Z"
                            fill="#1E1B4B"
                            opacity="0.78"
                          />
                          <path
                            d="M0 196 L0 174 L112 152 L226 182 L318 164 L436 184 L548 162 L640 178 L640 196 Z"
                            fill="#0F172A"
                            opacity="0.94"
                          />

                          {/* Alpine Lake & Sun Reflection Shimmer */}
                          <rect y="196" width="640" height="164" fill="url(#rawSea)" />
                          <ellipse cx="346" cy="204" rx="28" ry="2.5" fill="#FEF3C7" opacity="0.80" />
                          <ellipse cx="346" cy="212" rx="20" ry="2" fill="#FDE68A" opacity="0.62" />
                          <ellipse cx="346" cy="221" rx="14" ry="1.8" fill="#FDBA74" opacity="0.48" />
                          <ellipse cx="346" cy="231" rx="9" ry="1.5" fill="#FB923C" opacity="0.35" />

                          {/* Crisp Centered Sailboat Detail (Sharp & centered at 3.2x zoom!) */}
                          <path
                            d="M326 218 L368 218 L362 225 L332 225 Z"
                            fill="#090D16"
                          />
                          <path
                            d="M346 217 L346 190 L364 213 L346 213 Z"
                            fill="#FFFBEB"
                            opacity="0.95"
                          />
                          <path
                            d="M344 217 L344 195 L332 213 L344 213 Z"
                            fill="#FED7AA"
                            opacity="0.82"
                          />

                          {/* Foreground Pine Silhouette */}
                          <path
                            d="M0 360 L0 286 L55 262 L106 296 L158 274 L214 316 L264 360 Z"
                            fill="#050811"
                          />
                        </svg>
                      </div>

                      {/* Subtle Pinch-to-Zoom Gesture Indicator Rings */}
                      <div
                        style={{
                          position: 'absolute',
                          inset: 0,
                          pointerEvents: 'none',
                          opacity: pinchRingOpacity,
                        }}
                      >
                        <div
                          style={{
                            position: 'absolute',
                            left: `${42 - imgZoomT * 10}%`,
                            top: `${56 + imgZoomT * 8}%`,
                            width: 34,
                            height: 34,
                            borderRadius: '50%',
                            border: '2px solid rgba(255,255,255,0.85)',
                            background: 'rgba(56,189,248,0.24)',
                            transform: 'translate(-50%, -50%)',
                          }}
                        />
                        <div
                          style={{
                            position: 'absolute',
                            left: `${62 + imgZoomT * 10}%`,
                            top: `${38 - imgZoomT * 8}%`,
                            width: 34,
                            height: 34,
                            borderRadius: '50%',
                            border: '2px solid rgba(255,255,255,0.85)',
                            background: 'rgba(255,107,53,0.28)',
                            transform: 'translate(-50%, -50%)',
                          }}
                        />
                      </div>

                      {/* Bottom-Left EXIF / Resolution Chip */}
                      <div
                        style={{
                          position: 'absolute',
                          bottom: 14,
                          left: 14,
                          padding: '6px 12px',
                          borderRadius: 999,
                          background: 'rgba(11, 16, 27, 0.90)',
                          border: '1px solid rgba(255,255,255,0.22)',
                          boxShadow: '0 8px 22px rgba(0,0,0,0.55)',
                          fontFamily: FONT_MONO,
                          fontSize: 12.5,
                          fontWeight: 700,
                          color: '#E2E8F0',
                          zIndex: 10,
                        }}
                      >
                        4000×3000 • 24.8 MB RAW
                      </div>

                      {/* Bottom-Right Active Zoom & Reset Pill (matches MediaPlayerScreen.kt) */}
                      <div
                        style={{
                          position: 'absolute',
                          bottom: 12,
                          right: 14,
                          padding: '7px 15px',
                          borderRadius: 999,
                          background: 'rgba(11, 16, 27, 0.92)',
                          border: `1.5px solid ${
                            imgZoom > 1.05
                              ? MOLTEN_STAGE.moltenOrange
                              : 'rgba(255,255,255,0.24)'
                          }`,
                          boxShadow:
                            imgZoom > 1.05
                              ? '0 10px 28px rgba(0,0,0,0.65), 0 0 18px rgba(255,107,53,0.28)'
                              : '0 10px 28px rgba(0,0,0,0.65)',
                          fontFamily: FONT_MONO,
                          fontSize: 13.5,
                          fontWeight: 800,
                          color: '#F8FAFC',
                          zIndex: 10,
                        }}
                      >
                        {imgZoomLabel}
                      </div>
                    </div>
                  </div>
                )}

                {/* LAYER 3B: Built-in PDF Reader Glass Card (Slides in after Image Zoom fades out!) */}
                {pdfCardP > 0.01 && (
                  <div
                    style={{
                      position: 'absolute',
                      inset: 0,
                      opacity: pdfCardP,
                      transform: `translateY(${
                        (1 - pdfCardP) * 28
                      }px) scale(${0.96 + pdfCardP * 0.04})`,
                      padding: '16px 18px 18px',
                      borderRadius: 28,
                      background:
                        'linear-gradient(160deg, rgba(22,30,49,0.98) 0%, rgba(15,21,36,0.98) 100%)',
                      border: '1.5px solid rgba(56, 189, 248, 0.36)',
                      boxShadow: '0 24px 56px rgba(0,0,0,0.65)',
                      display: 'flex',
                      flexDirection: 'column',
                      gap: 12,
                    }}
                  >
                    {/* Card Header */}
                    <div
                      style={{
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: 'space-between',
                        gap: 10,
                        flexShrink: 0,
                      }}
                    >
                      <div
                        style={{
                          display: 'flex',
                          alignItems: 'center',
                          gap: 12,
                          minWidth: 0,
                        }}
                      >
                        <div
                          style={{
                            width: 42,
                            height: 42,
                            borderRadius: 13,
                            background: 'rgba(225, 29, 72, 0.18)',
                            border: '1px solid rgba(225, 29, 72, 0.48)',
                            display: 'flex',
                            alignItems: 'center',
                            justifyContent: 'center',
                            fontFamily: FONT_MONO,
                            fontSize: 13,
                            fontWeight: 800,
                            color: '#FB7185',
                            flexShrink: 0,
                          }}
                        >
                          PDF
                        </div>
                        <div style={{minWidth: 0}}>
                          <div
                            style={{
                              fontFamily: FONT_SANS,
                              fontSize: 17.5,
                              fontWeight: 800,
                              color: '#F8FAFC',
                              whiteSpace: 'nowrap',
                              overflow: 'hidden',
                              textOverflow: 'ellipsis',
                            }}
                          >
                            DocumentPreview • invoice_2026_q4.pdf
                          </div>
                          <div
                            style={{
                              fontSize: 13.5,
                              fontWeight: 600,
                              color: MOLTEN_STAGE.steelCyan,
                              marginTop: 2,
                            }}
                          >
                            Built-in PdfRenderer • Tanpa App Tambahan
                          </div>
                        </div>
                      </div>

                      <span
                        style={{
                          fontFamily: FONT_MONO,
                          fontSize: 12.5,
                          fontWeight: 800,
                          padding: '6px 12px',
                          borderRadius: 999,
                          background: 'rgba(16, 185, 129, 0.18)',
                          border: '1px solid rgba(16, 185, 129, 0.48)',
                          color: '#6EE7B7',
                          whiteSpace: 'nowrap',
                          flexShrink: 0,
                        }}
                      >
                        Zero App Lain
                      </span>
                    </div>

                    {/* PDF Reader Canvas with Animated Zoom (1.0x -> 2.2x) */}
                    <div
                      style={{
                        flex: 1,
                        minHeight: 0,
                        position: 'relative',
                        borderRadius: 20,
                        overflow: 'hidden',
                        background: '#090D16',
                        border: '1px solid rgba(255,255,255,0.12)',
                        display: 'flex',
                        alignItems: 'center',
                        justifyContent: 'center',
                      }}
                    >
                      {/* Vector-Sharp A4 Invoice Document Page */}
                      <div
                        style={{
                          width: 280,
                          padding: '10px 15px 12px',
                          borderRadius: 8,
                          background: '#FFFFFF',
                          color: '#0F172A',
                          boxShadow: '0 18px 44px rgba(0,0,0,0.62)',
                          transform: `translateY(${pdfPanY}px) scale(${pdfZoom})`,
                          transformOrigin: '50% 0%',
                          display: 'flex',
                          flexDirection: 'column',
                          gap: 6,
                          position: 'relative',
                          overflow: 'hidden',
                        }}
                      >
                        {/* Top Accent Bar */}
                        <div
                          style={{
                            position: 'absolute',
                            top: 0,
                            left: 0,
                            right: 0,
                            height: 4,
                            background: `linear-gradient(90deg, ${MOLTEN_STAGE.moltenOrange}, ${MOLTEN_STAGE.steelCyan})`,
                          }}
                        />

                        {/* Invoice Title Row */}
                        <div
                          style={{
                            display: 'flex',
                            justifyContent: 'space-between',
                            alignItems: 'flex-start',
                            paddingTop: 3,
                            borderBottom: '1px solid #E2E8F0',
                            paddingBottom: 6,
                          }}
                        >
                          <div>
                            <div
                              style={{
                                fontFamily: FONT_SANS,
                                fontSize: 12.5,
                                fontWeight: 800,
                                color: '#0F172A',
                                letterSpacing: '-0.02em',
                              }}
                            >
                              FERRO CORP
                            </div>
                            <div
                              style={{
                                fontFamily: FONT_MONO,
                                fontSize: 8.5,
                                fontWeight: 600,
                                color: '#64748B',
                                marginTop: 1,
                              }}
                            >
                              INVOICE #INV-2026-Q4
                            </div>
                          </div>

                          <div
                            style={{
                              padding: '2.5px 7px',
                              borderRadius: 5,
                              background: '#DCFCE7',
                              border: '1px solid #16A34A',
                              fontFamily: FONT_MONO,
                              fontSize: 8,
                              fontWeight: 800,
                              color: '#15803D',
                            }}
                          >
                            PAID
                          </div>
                        </div>

                        {/* Meta Strip */}
                        <div
                          style={{
                            display: 'flex',
                            justifyContent: 'space-between',
                            fontSize: 8,
                            color: '#475569',
                          }}
                        >
                          <div>
                            <div style={{fontWeight: 700, color: '#0F172A'}}>
                              PT Nusantara Digital
                            </div>
                            <div>Jakarta • Enterprise Suite</div>
                          </div>
                          <div style={{textAlign: 'right'}}>
                            <div style={{fontFamily: FONT_MONO, fontWeight: 700}}>
                              12 Dec 2026
                            </div>
                            <div>Ref: FF-8842</div>
                          </div>
                        </div>

                        {/* Itemized Table */}
                        <div
                          style={{
                            border: '1px solid #E2E8F0',
                            borderRadius: 6,
                            overflow: 'hidden',
                          }}
                        >
                          <div
                            style={{
                              display: 'flex',
                              justifyContent: 'space-between',
                              padding: '4px 7px',
                              background: '#F1F5F9',
                              fontFamily: FONT_MONO,
                              fontSize: 7.5,
                              fontWeight: 700,
                              color: '#475569',
                            }}
                          >
                            <span>DESCRIPTION</span>
                            <span>AMOUNT</span>
                          </div>
                          {[
                            {item: 'Rust FTS5 Core Engine', amt: 'Rp 4.500.000'},
                            {item: 'Media3 HDR Pipeline', amt: 'Rp 2.800.000'},
                            {item: 'XChaCha20 Vault Pro', amt: 'Rp 3.200.000'},
                          ].map((row, idx) => (
                            <div
                              key={row.item}
                              style={{
                                display: 'flex',
                                justifyContent: 'space-between',
                                padding: '4.5px 7px',
                                borderTop: '1px solid #F1F5F9',
                                background: idx % 2 === 1 ? '#F8FAFC' : '#FFFFFF',
                                fontSize: 8,
                                fontWeight: 600,
                                color: '#1E293B',
                              }}
                            >
                              <span>{row.item}</span>
                              <span
                                style={{
                                  fontFamily: FONT_MONO,
                                  fontWeight: 700,
                                  color: '#0F172A',
                                }}
                              >
                                {row.amt}
                              </span>
                            </div>
                          ))}
                        </div>

                        {/* Total Box */}
                        <div
                          style={{
                            display: 'flex',
                            alignItems: 'center',
                            justifyContent: 'space-between',
                            padding: '6px 9px',
                            borderRadius: 6,
                            background: '#FFF7ED',
                            border: '1px solid #FDBA74',
                          }}
                        >
                          <span
                            style={{
                              fontFamily: FONT_MONO,
                              fontSize: 8,
                              fontWeight: 800,
                              color: '#C2410C',
                            }}
                          >
                            TOTAL SETTLED
                          </span>
                          <span
                            style={{
                              fontFamily: FONT_MONO,
                              fontSize: 10.5,
                              fontWeight: 800,
                              color: '#0F172A',
                            }}
                          >
                            Rp 10.500.000
                          </span>
                        </div>

                        {/* Crisp Payment Notes & Signature Block (gives realistic A4 sheet height at 1.0x) */}
                        <div
                          style={{
                            padding: '6px 8px',
                            borderRadius: 5,
                            background: '#F8FAFC',
                            border: '1px solid #E2E8F0',
                            fontSize: 7,
                            lineHeight: 1.4,
                            color: '#64748B',
                          }}
                        >
                          <div style={{fontWeight: 700, color: '#334155'}}>
                            Payment &amp; Verification Notes
                          </div>
                          <div>
                            Licensed offline-first Android storage &amp; media
                            engine. Verified SHA-256 checksum on device.
                          </div>
                        </div>

                        {/* Crisp Footer + Mini Barcode SVG */}
                        <div
                          style={{
                            display: 'flex',
                            alignItems: 'center',
                            justifyContent: 'space-between',
                            paddingTop: 6,
                            marginTop: 4,
                            borderTop: '1px dashed #CBD5E1',
                          }}
                        >
                          <div
                            style={{
                              fontFamily: FONT_MONO,
                              fontSize: 7,
                              color: '#64748B',
                            }}
                          >
                            invoice_2026_q4.pdf • Signed
                          </div>
                          <svg width="50" height="12" viewBox="0 0 54 14">
                            <rect x="0" y="0" width="2" height="14" fill="#0F172A" />
                            <rect x="4" y="0" width="1" height="14" fill="#0F172A" />
                            <rect x="7" y="0" width="3" height="14" fill="#0F172A" />
                            <rect x="12" y="0" width="1" height="14" fill="#0F172A" />
                            <rect x="15" y="0" width="2" height="14" fill="#0F172A" />
                            <rect x="19" y="0" width="3" height="14" fill="#0F172A" />
                            <rect x="24" y="0" width="1" height="14" fill="#0F172A" />
                            <rect x="27" y="0" width="2" height="14" fill="#0F172A" />
                            <rect x="31" y="0" width="1" height="14" fill="#0F172A" />
                            <rect x="34" y="0" width="3" height="14" fill="#0F172A" />
                            <rect x="39" y="0" width="2" height="14" fill="#0F172A" />
                            <rect x="43" y="0" width="1" height="14" fill="#0F172A" />
                            <rect x="46" y="0" width="3" height="14" fill="#0F172A" />
                            <rect x="51" y="0" width="2" height="14" fill="#0F172A" />
                          </svg>
                        </div>
                      </div>

                      {/* Floating Page Chip */}
                      <div
                        style={{
                          position: 'absolute',
                          bottom: 14,
                          left: 14,
                          padding: '6px 12px',
                          borderRadius: 999,
                          background: 'rgba(11, 16, 27, 0.90)',
                          border: '1px solid rgba(255,255,255,0.22)',
                          boxShadow: '0 8px 22px rgba(0,0,0,0.55)',
                          fontFamily: FONT_MONO,
                          fontSize: 12.5,
                          fontWeight: 700,
                          color: '#E2E8F0',
                          zIndex: 10,
                        }}
                      >
                        Page 1 of 4
                      </div>

                      {/* Floating Interactive Zoom Pill (- 2.2x +) */}
                      <div
                        style={{
                          position: 'absolute',
                          bottom: 12,
                          right: 14,
                          display: 'flex',
                          alignItems: 'center',
                          gap: 10,
                          padding: '6px 14px',
                          borderRadius: 999,
                          background: 'rgba(11, 16, 27, 0.92)',
                          border: '1.5px solid rgba(56, 189, 248, 0.52)',
                          boxShadow: '0 10px 28px rgba(0,0,0,0.65)',
                          zIndex: 10,
                        }}
                      >
                        <div
                          style={{
                            width: 26,
                            height: 26,
                            borderRadius: '50%',
                            background: 'rgba(255,255,255,0.12)',
                            display: 'flex',
                            alignItems: 'center',
                            justifyContent: 'center',
                            fontFamily: FONT_MONO,
                            fontSize: 16,
                            fontWeight: 800,
                            color: '#CBD5E1',
                          }}
                        >
                          −
                        </div>
                        <span
                          style={{
                            fontFamily: FONT_MONO,
                            fontSize: 14,
                            fontWeight: 800,
                            color: '#F8FAFC',
                            minWidth: 46,
                            textAlign: 'center',
                          }}
                        >
                          {pdfZoomLabel}
                        </span>
                        <div
                          style={{
                            width: 26,
                            height: 26,
                            borderRadius: '50%',
                            background:
                              pdfZoomT > 0.05
                                ? 'rgba(56, 189, 248, 0.26)'
                                : 'rgba(255,255,255,0.12)',
                            border:
                              pdfZoomT > 0.05
                                ? `1px solid ${MOLTEN_STAGE.steelCyan}`
                                : '1px solid transparent',
                            display: 'flex',
                            alignItems: 'center',
                            justifyContent: 'center',
                            fontFamily: FONT_MONO,
                            fontSize: 16,
                            fontWeight: 800,
                            color: MOLTEN_STAGE.steelCyan,
                          }}
                        >
                          +
                        </div>
                      </div>
                    </div>
                  </div>
                )}
              </div>
            </div>
          )}
        </PhoneFrame>
      </div>
    </SceneEnvelope>
  );
};
