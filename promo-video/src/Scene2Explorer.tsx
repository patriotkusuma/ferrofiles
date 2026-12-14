import React from 'react';
import {interpolate, useCurrentFrame, useVideoConfig} from 'remotion';
import {
  APP_THEMES,
  AppThemePalette,
  FONT_MONO,
  FONT_SANS,
  MOLTEN_STAGE,
} from './theme';
import {GridIcon, ListIcon, SearchIcon} from './components/Icons';
import {
  EASE_IN_OUT,
  EASE_OUT,
  hexAlpha,
  mixHex,
  reveal,
  SceneEnvelope,
} from './components/Motion';
import {PhoneFrame, PhoneSurfaceStyle} from './components/PhoneShell';
import {SceneCaption} from './components/SceneCaption';

interface ExplorerFileItem {
  name: string;
  ext: string;
  badgeColor: string;
  size: string;
  date: string;
  folder: string;
}

const MATCHED_FILES: ExplorerFileItem[] = [
  {
    name: 'invoice_2026_q4.pdf',
    ext: 'PDF',
    badgeColor: '#E11D48',
    size: '2.4 MB',
    date: '12 Dec 2026',
    folder: 'Documents/Finance',
  },
  {
    name: 'invoice_2026_notes.md',
    ext: 'MD',
    badgeColor: '#4F46E5',
    size: '18.6 KB',
    date: '12 Dec 2026',
    folder: 'Documents/Notes',
  },
  {
    name: 'invoice_2026_pack.7z',
    ext: '7Z',
    badgeColor: '#FFB300',
    size: '48.2 MB',
    date: '11 Dec 2026',
    folder: 'Archives/2026',
  },
  {
    name: 'invoice_2026_audit.xlsx',
    ext: 'XLS',
    badgeColor: '#10B981',
    size: '1.1 MB',
    date: '10 Dec 2026',
    folder: 'Documents/Audit',
  },
  {
    name: 'invoice_2026_scan.jpg',
    ext: 'JPG',
    badgeColor: '#E65100',
    size: '3.8 MB',
    date: '09 Dec 2026',
    folder: 'Camera/Receipts',
  },
  {
    name: 'invoice_2026_sync.rs',
    ext: 'RS',
    badgeColor: '#0D9488',
    size: '42.8 KB',
    date: '08 Dec 2026',
    folder: 'Projects/Ferro',
  },
  {
    name: 'invoice_2026_terms.txt',
    ext: 'TXT',
    badgeColor: '#6366F1',
    size: '12.4 KB',
    date: '07 Dec 2026',
    folder: 'Documents/Legal',
  },
  {
    name: 'invoice_2026_backup.tar',
    ext: 'TAR',
    badgeColor: '#F59E0B',
    size: '64.0 MB',
    date: '06 Dec 2026',
    folder: 'Archives/Monthly',
  },
];

const THEME_SEQUENCE: Array<{
  palette: AppThemePalette;
  bgStops: [string, string];
  cardHex: string;
  cardAlpha: number;
  borderHex: string;
  borderAlpha: number;
  barHex: string;
  barAlpha: number;
}> = [
  {
    palette: APP_THEMES.molten,
    bgStops: ['#0B0E17', '#111625'],
    cardHex: '#FFFFFF',
    cardAlpha: 0.11,
    borderHex: '#FFFFFF',
    borderAlpha: 0.2,
    barHex: '#131A2B',
    barAlpha: 0.9,
  },
  {
    palette: APP_THEMES.nordic,
    bgStops: ['#F5F7FA', '#EDF2F7'],
    cardHex: '#FFFFFF',
    cardAlpha: 1,
    borderHex: '#CBD5E1',
    borderAlpha: 0.9,
    barHex: '#FFFFFF',
    barAlpha: 0.96,
  },
  {
    palette: APP_THEMES.cyber,
    bgStops: ['#080B14', '#0D1224'],
    cardHex: '#111629',
    cardAlpha: 0.96,
    borderHex: '#2A355B',
    borderAlpha: 1,
    barHex: '#131930',
    barAlpha: 0.96,
  },
  {
    palette: APP_THEMES.obsidian,
    bgStops: ['#090C12', '#0E131D'],
    cardHex: '#131823',
    cardAlpha: 0.96,
    borderHex: '#232B3A',
    borderAlpha: 1,
    barHex: '#151B27',
    barAlpha: 0.98,
  },
];

function interpolateSurface(
  frame: number,
  durationInFrames: number
): {
  surface: PhoneSurfaceStyle;
  activeIndex: number;
  palettePulse: number;
} {
  // Proportional 4-theme cycle synchronized across scene duration:
  // Molten Glass -> Nordic Light -> Cyber Neon -> Obsidian Dark
  const t1Start = Math.round(durationInFrames * 0.21);
  const t1End = Math.round(durationInFrames * 0.27);
  const t2Start = Math.round(durationInFrames * 0.48);
  const t2End = Math.round(durationInFrames * 0.54);
  const t3Start = Math.round(durationInFrames * 0.74);
  const t3End = Math.round(durationInFrames * 0.80);

  let iA = 0;
  let iB = 0;
  let t = 0;
  let activeIndex = 0;

  if (frame < t1Start) {
    iA = 0;
    iB = 0;
    activeIndex = 0;
  } else if (frame < t1End) {
    iA = 0;
    iB = 1;
    t = interpolate(frame, [t1Start, t1End], [0, 1], {easing: EASE_IN_OUT});
    activeIndex = t < 0.5 ? 0 : 1;
  } else if (frame < t2Start) {
    iA = 1;
    iB = 1;
    activeIndex = 1;
  } else if (frame < t2End) {
    iA = 1;
    iB = 2;
    t = interpolate(frame, [t2Start, t2End], [0, 1], {easing: EASE_IN_OUT});
    activeIndex = t < 0.5 ? 1 : 2;
  } else if (frame < t3Start) {
    iA = 2;
    iB = 2;
    activeIndex = 2;
  } else if (frame < t3End) {
    iA = 2;
    iB = 3;
    t = interpolate(frame, [t3Start, t3End], [0, 1], {easing: EASE_IN_OUT});
    activeIndex = t < 0.5 ? 2 : 3;
  } else {
    iA = 3;
    iB = 3;
    activeIndex = 3;
  }

  const A = THEME_SEQUENCE[iA];
  const B = THEME_SEQUENCE[iB];

  const bgTop = mixHex(A.bgStops[0], B.bgStops[0], t);
  const bgBot = mixHex(A.bgStops[1], B.bgStops[1], t);
  const cardAlpha = A.cardAlpha + (B.cardAlpha - A.cardAlpha) * t;
  const borderAlpha = A.borderAlpha + (B.borderAlpha - A.borderAlpha) * t;
  const barAlpha = A.barAlpha + (B.barAlpha - A.barAlpha) * t;

  const isDark =
    t < 0.5 ? A.palette.isDark : B.palette.isDark;

  const cardRgb = mixHex(A.cardHex, B.cardHex, t).replace('rgb(', '').replace(')', '');
  const borderRgb = mixHex(A.borderHex, B.borderHex, t).replace('rgb(', '').replace(')', '');
  const barRgb = mixHex(A.barHex, B.barHex, t).replace('rgb(', '').replace(')', '');

  const pulse1 = Math.max(0, 1 - Math.abs(frame - (t1Start + t1End) / 2) / 10);
  const pulse2 = Math.max(0, 1 - Math.abs(frame - (t2Start + t2End) / 2) / 10);
  const pulse3 = Math.max(0, 1 - Math.abs(frame - (t3Start + t3End) / 2) / 10);

  return {
    activeIndex,
    palettePulse: Math.max(pulse1, pulse2, pulse3),
    surface: {
      isDark,
      bgGradient: `linear-gradient(180deg, ${bgTop} 0%, ${bgBot} 100%)`,
      cardBg: `rgba(${cardRgb}, ${cardAlpha.toFixed(3)})`,
      cardBorder: `rgba(${borderRgb}, ${borderAlpha.toFixed(3)})`,
      floatingBarBg: `rgba(${barRgb}, ${barAlpha.toFixed(3)})`,
      floatingBarBorder: `rgba(${borderRgb}, ${Math.max(borderAlpha, 0.25).toFixed(3)})`,
      primary: mixHex(A.palette.primary, B.palette.primary, t),
      secondary: mixHex(A.palette.secondary, B.palette.secondary, t),
      textPrimary: mixHex(A.palette.textPrimary, B.palette.textPrimary, t),
      textSecondary: mixHex(A.palette.textSecondary, B.palette.textSecondary, t),
      glowTop: t < 0.5 ? A.palette.glowTop : B.palette.glowTop,
      glowBottom: t < 0.5 ? A.palette.glowBottom : B.palette.glowBottom,
    },
  };
}

export const Scene2Explorer: React.FC = () => {
  const frame = useCurrentFrame();
  const {durationInFrames} = useVideoConfig();
  const phoneEnter = reveal(frame, 4, 24, EASE_OUT);

  const {surface, activeIndex, palettePulse} = interpolateSurface(
    frame,
    durationInFrames
  );
  const activePalette = THEME_SEQUENCE[activeIndex].palette;

  // FTS5 typing animation synchronized with opening of VO_2 ("Cari dokumen seketika...")
  const searchQuery = 'invoice_2026';
  const typeStart = Math.round(durationInFrames * 0.06);
  const typeEnd = Math.round(durationInFrames * 0.24);
  const typedLen = Math.round(
    interpolate(frame, [typeStart, typeEnd], [0, searchQuery.length], {
      extrapolateLeft: 'clamp',
      extrapolateRight: 'clamp',
    })
  );
  const visibleQuery = searchQuery.slice(0, typedLen);
  const cursorVisible = frame >= typeStart && frame < typeEnd + 14 && frame % 12 < 7;
  const ftsBadgeP = reveal(frame, typeEnd - 4, 14);

  // List -> Grid morph synchronized with VO_2 ("...atur tampilan List atau Grid...")
  const morphStart = Math.round(durationInFrames * 0.34);
  const morphDur = Math.round(durationInFrames * 0.12);
  const gridMorph = reveal(frame, morphStart, morphDur, EASE_IN_OUT);
  const listOpacity = 1 - gridMorph;
  const gridOpacity = gridMorph;

  return (
    <SceneEnvelope
      durationInFrames={durationInFrames}
      fadeInFrames={14}
      fadeOutFrames={14}
    >
      <SceneCaption
        kicker="01 • EXPLORER & 4 LIVE THEMES"
        headline="Cari Kilat. 4 Tema Live."
        subline="SQLite FTS5 Search • List / Grid Morph • Material Extension Badges"
        accentColor={MOLTEN_STAGE.moltenOrange}
      />

      {/* Floating Phone Mockup */}
      <div
        style={{
          position: 'absolute',
          top: 344,
          left: '50%',
          transform: `translateX(-50%) translateY(${(1 - phoneEnter) * 65}px)`,
          opacity: phoneEnter,
        }}
      >
        <PhoneFrame
          surface={surface}
          activeNav="explorer"
          palettePulse={palettePulse}
        >
          <div
            style={{
              padding: '8px 20px 180px',
              height: '100%',
              display: 'flex',
              flexDirection: 'column',
              gap: 14,
              position: 'relative',
            }}
          >
            {/* FTS5 Search Bar */}
            <div
              style={{
                height: 60,
                borderRadius: 20,
                background: surface.cardBg,
                border: `1.5px solid ${
                  typedLen > 0 ? surface.primary : surface.cardBorder
                }`,
                padding: '0 18px',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                gap: 12,
                boxShadow: !surface.isDark
                  ? '0 4px 14px rgba(15,23,42,0.06)'
                  : 'none',
              }}
            >
              <div style={{display: 'flex', alignItems: 'center', gap: 12}}>
                <SearchIcon size={20} color={surface.primary} />
                <span
                  style={{
                    fontFamily: FONT_MONO,
                    fontSize: 20,
                    fontWeight: 600,
                    color:
                      typedLen > 0
                        ? surface.textPrimary
                        : surface.textSecondary,
                  }}
                >
                  {typedLen > 0 ? visibleQuery : 'Search files (FTS5)...'}
                  {cursorVisible && (
                    <span
                      style={{
                        display: 'inline-block',
                        width: 2.5,
                        height: 22,
                        background: surface.primary,
                        marginLeft: 3,
                        verticalAlign: 'middle',
                      }}
                    />
                  )}
                </span>
              </div>

              <div
                style={{
                  opacity: ftsBadgeP,
                  padding: '5px 12px',
                  borderRadius: 999,
                  background: `${surface.secondary}24`,
                  border: `1px solid ${surface.secondary}66`,
                  fontFamily: FONT_MONO,
                  fontSize: 14,
                  fontWeight: 700,
                  color: surface.secondary,
                  whiteSpace: 'nowrap',
                }}
              >
                8 hits • 8ms
              </div>
            </div>

            {/* Breadcrumb + List/Grid Morph Toggle */}
            <div
              style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                padding: '0 4px',
              }}
            >
              <div
                style={{
                  fontFamily: FONT_MONO,
                  fontSize: 15,
                  fontWeight: 600,
                  color: surface.textSecondary,
                }}
              >
                Internal <span style={{color: surface.primary}}>/</span>{' '}
                Documents <span style={{color: surface.primary}}>/</span> 2026
              </div>

              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  gap: 6,
                  padding: 4,
                  borderRadius: 14,
                  background: surface.cardBg,
                  border: `1px solid ${surface.cardBorder}`,
                }}
              >
                <div
                  style={{
                    padding: '6px 12px',
                    borderRadius: 10,
                    background:
                      gridMorph < 0.5 ? surface.primary : 'transparent',
                    display: 'flex',
                    alignItems: 'center',
                    gap: 6,
                    fontSize: 14,
                    fontWeight: 700,
                    color:
                      gridMorph < 0.5 ? '#FFFFFF' : surface.textSecondary,
                  }}
                >
                  <ListIcon
                    size={16}
                    color={
                      gridMorph < 0.5 ? '#FFFFFF' : surface.textSecondary
                    }
                  />
                  <span>List</span>
                </div>
                <div
                  style={{
                    padding: '6px 12px',
                    borderRadius: 10,
                    background:
                      gridMorph >= 0.5 ? surface.primary : 'transparent',
                    display: 'flex',
                    alignItems: 'center',
                    gap: 6,
                    fontSize: 14,
                    fontWeight: 700,
                    color:
                      gridMorph >= 0.5
                        ? activePalette.onPrimary
                        : surface.textSecondary,
                  }}
                >
                  <GridIcon
                    size={16}
                    color={
                      gridMorph >= 0.5
                        ? activePalette.onPrimary
                        : surface.textSecondary
                    }
                  />
                  <span>Grid</span>
                </div>
              </div>
            </div>

            {/* File Viewport (List View morphing into Grid View) */}
            <div style={{position: 'relative', flex: 1}}>
              {/* LIST VIEW */}
              {listOpacity > 0.01 && (
                <div
                  style={{
                    position: 'absolute',
                    inset: 0,
                    opacity: listOpacity,
                    transform: `scale(${1 - gridMorph * 0.04})`,
                    display: 'flex',
                    flexDirection: 'column',
                    gap: 10,
                  }}
                >
                  {MATCHED_FILES.map((file, idx) => {
                    const rowP = reveal(frame, 10 + idx * 4, 14);
                    return (
                      <div
                        key={file.name}
                        style={{
                          opacity: rowP,
                          transform: `translateY(${(1 - rowP) * 14}px)`,
                          padding: '11px 15px',
                          borderRadius: 20,
                          background: surface.cardBg,
                          border: `1px solid ${surface.cardBorder}`,
                          display: 'flex',
                          alignItems: 'center',
                          gap: 15,
                          boxShadow: !surface.isDark
                            ? '0 2px 10px rgba(15,23,42,0.05)'
                            : 'none',
                        }}
                      >
                        {/* Material-style Extension Badge */}
                        <div
                          style={{
                            width: 54,
                            height: 54,
                            borderRadius: 15,
                            background: hexAlpha(file.badgeColor, 0.18),
                            border: `1.5px solid ${hexAlpha(
                              file.badgeColor,
                              0.48
                            )}`,
                            display: 'flex',
                            alignItems: 'center',
                            justifyContent: 'center',
                            fontFamily: FONT_MONO,
                            fontSize: 15,
                            fontWeight: 800,
                            color: file.badgeColor,
                            flexShrink: 0,
                          }}
                        >
                          .{file.ext}
                        </div>

                        <div style={{flex: 1, minWidth: 0}}>
                          <div
                            style={{
                              fontFamily: FONT_SANS,
                              fontSize: 19,
                              fontWeight: 700,
                              color: surface.textPrimary,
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
                              fontSize: 14,
                              color: surface.textSecondary,
                              marginTop: 3,
                            }}
                          >
                            {file.folder} • {file.date}
                          </div>
                        </div>

                        <div
                          style={{
                            fontFamily: FONT_MONO,
                            fontSize: 15,
                            fontWeight: 700,
                            color: surface.primary,
                            whiteSpace: 'nowrap',
                          }}
                        >
                          {file.size}
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}

              {/* GRID VIEW */}
              {gridOpacity > 0.01 && (
                <div
                  style={{
                    position: 'absolute',
                    inset: 0,
                    opacity: gridOpacity,
                    transform: `scale(${0.95 + gridMorph * 0.05})`,
                    display: 'grid',
                    gridTemplateColumns: '1fr 1fr',
                    gap: 13,
                    alignContent: 'start',
                  }}
                >
                  {MATCHED_FILES.map((file) => (
                    <div
                      key={file.name}
                      style={{
                        padding: '16px 16px 14px',
                        borderRadius: 22,
                        background: surface.cardBg,
                        border: `1px solid ${surface.cardBorder}`,
                        display: 'flex',
                        flexDirection: 'column',
                        gap: 12,
                        boxShadow: !surface.isDark
                          ? '0 4px 14px rgba(15,23,42,0.06)'
                          : 'none',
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
                            width: 60,
                            height: 60,
                            borderRadius: 17,
                            background: hexAlpha(file.badgeColor, 0.19),
                            border: `1.5px solid ${hexAlpha(
                              file.badgeColor,
                              0.52
                            )}`,
                            display: 'flex',
                            alignItems: 'center',
                            justifyContent: 'center',
                            fontFamily: FONT_MONO,
                            fontSize: 17,
                            fontWeight: 800,
                            color: file.badgeColor,
                          }}
                        >
                          .{file.ext}
                        </div>
                        <span
                          style={{
                            fontFamily: FONT_MONO,
                            fontSize: 14,
                            fontWeight: 700,
                            color: surface.primary,
                          }}
                        >
                          {file.size}
                        </span>
                      </div>

                      <div>
                        <div
                          style={{
                            fontSize: 18,
                            fontWeight: 700,
                            color: surface.textPrimary,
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
                            fontSize: 13.5,
                            color: surface.textSecondary,
                            marginTop: 4,
                          }}
                        >
                          {file.folder}
                        </div>
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>
          </div>

          {/* Live Theme Switcher Pill above Bottom Nav */}
          <div
            style={{
              position: 'absolute',
              left: 22,
              right: 22,
              bottom: 112,
              padding: '12px 18px',
              borderRadius: 22,
              background: surface.floatingBarBg,
              border: `1.5px solid ${surface.primary}66`,
              boxShadow: `0 10px 28px rgba(0,0,0,0.34), 0 0 24px ${surface.primary}22`,
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'space-between',
              zIndex: 24,
            }}
          >
            <div style={{display: 'flex', flexDirection: 'column', gap: 2}}>
              <span
                style={{
                  fontFamily: FONT_MONO,
                  fontSize: 12.5,
                  fontWeight: 600,
                  letterSpacing: '0.07em',
                  color: surface.secondary,
                }}
              >
                LIVE THEME SWITCHER
              </span>
              <span
                style={{
                  fontSize: 19,
                  fontWeight: 800,
                  color: surface.textPrimary,
                }}
              >
                {activePalette.displayName}
              </span>
            </div>

            <div style={{display: 'flex', alignItems: 'center', gap: 10}}>
              {THEME_SEQUENCE.map((item, idx) => {
                const selected = idx === activeIndex;
                return (
                  <div
                    key={item.palette.key}
                    style={{
                      display: 'flex',
                      alignItems: 'center',
                      gap: 6,
                      padding: selected ? '6px 12px' : '6px',
                      borderRadius: 999,
                      background: selected
                        ? `${item.palette.primary}28`
                        : 'rgba(148,163,184,0.14)',
                      border: `1.5px solid ${
                        selected ? item.palette.primary : 'transparent'
                      }`,
                    }}
                  >
                    <span
                      style={{
                        width: 14,
                        height: 14,
                        borderRadius: '50%',
                        background: `linear-gradient(135deg, ${item.palette.primary}, ${item.palette.secondary})`,
                        boxShadow: selected
                          ? `0 0 10px ${item.palette.primary}`
                          : 'none',
                      }}
                    />
                    {selected && (
                      <span
                        style={{
                          fontFamily: FONT_MONO,
                          fontSize: 13,
                          fontWeight: 700,
                          color: surface.textPrimary,
                        }}
                      >
                        {idx + 1}/4
                      </span>
                    )}
                  </div>
                );
              })}
            </div>
          </div>
        </PhoneFrame>
      </div>
    </SceneEnvelope>
  );
};
