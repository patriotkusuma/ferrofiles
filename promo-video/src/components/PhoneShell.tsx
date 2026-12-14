import React from 'react';
import {Img, staticFile} from 'remotion';
import {FONT_MONO, FONT_SANS} from '../theme';
import {
  CleanerIcon,
  FolderIcon,
  GalleryIcon,
  MenuIcon,
  PaletteIcon,
  StoragePieIcon,
} from './Icons';

export interface PhoneSurfaceStyle {
  isDark: boolean;
  bgGradient: string;
  cardBg: string;
  cardBorder: string;
  floatingBarBg: string;
  floatingBarBorder: string;
  primary: string;
  secondary: string;
  textPrimary: string;
  textSecondary: string;
  glowTop: string;
  glowBottom: string;
}

export const PhoneFrame: React.FC<{
  surface: PhoneSurfaceStyle;
  activeNav: 'explorer' | 'gallery' | 'cleaner' | 'storage';
  showChrome?: boolean;
  palettePulse?: number;
  width?: number;
  height?: number;
  children: React.ReactNode;
}> = ({
  surface,
  activeNav,
  showChrome = true,
  palettePulse = 0,
  width = 760,
  height = 1390,
  children,
}) => {
  const statusFg = surface.isDark ? '#F8FAFC' : '#0F172A';

  return (
    <div
      style={{
        width,
        height,
        borderRadius: 56,
        padding: 13,
        background:
          'linear-gradient(145deg, rgba(255,255,255,0.24) 0%, rgba(148,163,184,0.10) 45%, rgba(255,255,255,0.18) 100%)',
        boxShadow:
          '0 42px 110px rgba(0,0,0,0.68), 0 0 0 1px rgba(255,255,255,0.14) inset',
        position: 'relative',
      }}
    >
      {/* Side hardware accents */}
      <div
        style={{
          position: 'absolute',
          right: -3,
          top: 230,
          width: 4,
          height: 92,
          borderRadius: 4,
          background: 'rgba(203,213,225,0.45)',
        }}
      />
      <div
        style={{
          position: 'absolute',
          right: -3,
          top: 350,
          width: 4,
          height: 54,
          borderRadius: 4,
          background: 'rgba(203,213,225,0.35)',
        }}
      />

      {/* Screen viewport */}
      <div
        style={{
          width: '100%',
          height: '100%',
          borderRadius: 45,
          overflow: 'hidden',
          background: surface.bgGradient,
          position: 'relative',
          display: 'flex',
          flexDirection: 'column',
          fontFamily: FONT_SANS,
          color: surface.textPrimary,
          border: '1px solid rgba(0,0,0,0.55)',
        }}
      >
        {/* In-app ambient orbs matching FerroBackground */}
        <div
          style={{
            position: 'absolute',
            left: '-14%',
            top: '-4%',
            width: 480,
            height: 480,
            borderRadius: '50%',
            background: `radial-gradient(circle, ${surface.glowTop} 0%, transparent 70%)`,
            pointerEvents: 'none',
          }}
        />
        <div
          style={{
            position: 'absolute',
            right: '-18%',
            bottom: '4%',
            width: 520,
            height: 520,
            borderRadius: '50%',
            background: `radial-gradient(circle, ${surface.glowBottom} 0%, transparent 70%)`,
            pointerEvents: 'none',
          }}
        />

        {/* Android Status Bar */}
        <div
          style={{
            height: 48,
            padding: '0 28px',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            position: 'relative',
            zIndex: 20,
            flexShrink: 0,
          }}
        >
          <span
            style={{
              fontFamily: FONT_MONO,
              fontSize: 17,
              fontWeight: 600,
              color: statusFg,
            }}
          >
            10:42
          </span>

          {/* Punch-hole camera */}
          <div
            style={{
              width: 22,
              height: 22,
              borderRadius: '50%',
              background: '#05070B',
              border: '2px solid rgba(255,255,255,0.10)',
              boxShadow: 'inset 0 0 6px rgba(56,189,248,0.28)',
            }}
          />

          <div
            style={{
              display: 'flex',
              alignItems: 'center',
              gap: 8,
              fontFamily: FONT_MONO,
              fontSize: 15,
              fontWeight: 600,
              color: statusFg,
            }}
          >
            <span>5G</span>
            <div
              style={{
                width: 30,
                height: 15,
                borderRadius: 4,
                border: `1.8px solid ${statusFg}`,
                padding: 2,
                display: 'flex',
                alignItems: 'center',
              }}
            >
              <div
                style={{
                  width: '86%',
                  height: '100%',
                  borderRadius: 2,
                  background: surface.primary,
                }}
              />
            </div>
          </div>
        </div>

        {/* FerroApp TopAppBar */}
        {showChrome && (
          <div
            style={{
              height: 76,
              padding: '0 20px',
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'space-between',
              position: 'relative',
              zIndex: 15,
              flexShrink: 0,
            }}
          >
            <div style={{display: 'flex', alignItems: 'center', gap: 14}}>
              <div
                style={{
                  width: 44,
                  height: 44,
                  borderRadius: '50%',
                  background: surface.cardBg,
                  border: `1px solid ${surface.cardBorder}`,
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'center',
                }}
              >
                <MenuIcon size={21} color={surface.textPrimary} />
              </div>

              <Img
                src={staticFile('ferrofiles-icon-1024.png')}
                style={{
                  width: 42,
                  height: 42,
                  borderRadius: 11,
                  boxShadow: '0 4px 12px rgba(0,0,0,0.25)',
                }}
              />

              <div style={{display: 'flex', flexDirection: 'column', gap: 1}}>
                <span
                  style={{
                    fontSize: 22,
                    fontWeight: 800,
                    color: surface.textPrimary,
                    lineHeight: 1.15,
                  }}
                >
                  FerroFiles
                </span>
                <span
                  style={{
                    fontSize: 14,
                    fontWeight: 700,
                    color: surface.primary,
                    lineHeight: 1.15,
                  }}
                >
                  Full • Rust Native
                </span>
              </div>
            </div>

            <div
              style={{
                width: 44,
                height: 44,
                borderRadius: '50%',
                background: surface.cardBg,
                border: `1.5px solid ${
                  palettePulse > 0.1 ? surface.primary : surface.cardBorder
                }`,
                transform: `scale(${1 + palettePulse * 0.12})`,
                boxShadow:
                  palettePulse > 0.1
                    ? `0 0 18px ${surface.primary}55`
                    : 'none',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'center',
              }}
            >
              <PaletteIcon size={21} color={surface.primary} />
            </div>
          </div>
        )}

        {/* Main Screen Content */}
        <div
          style={{
            flex: 1,
            position: 'relative',
            overflow: 'hidden',
            zIndex: 10,
          }}
        >
          {children}
        </div>

        {/* Floating Bottom Nav Pill */}
        {showChrome && (
          <div
            style={{
              position: 'absolute',
              left: 22,
              right: 22,
              bottom: 20,
              height: 76,
              borderRadius: 38,
              background: surface.floatingBarBg,
              border: `1px solid ${surface.floatingBarBorder}`,
              boxShadow: surface.isDark
                ? '0 14px 32px rgba(0,0,0,0.45)'
                : '0 12px 28px rgba(15,23,42,0.12)',
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'space-around',
              padding: '0 10px',
              zIndex: 25,
            }}
          >
            {[
              {id: 'explorer' as const, label: 'Explorer', Icon: FolderIcon},
              {id: 'gallery' as const, label: 'Gallery', Icon: GalleryIcon},
              {id: 'cleaner' as const, label: 'Cleaner', Icon: CleanerIcon},
              {id: 'storage' as const, label: 'Storage', Icon: StoragePieIcon},
            ].map((item) => {
              const active = item.id === activeNav;
              return (
                <div
                  key={item.id}
                  style={{
                    flex: 1,
                    height: 54,
                    borderRadius: 27,
                    background: active ? `${surface.primary}22` : 'transparent',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    gap: 7,
                  }}
                >
                  <item.Icon
                    size={20}
                    color={active ? surface.primary : surface.textSecondary}
                  />
                  <span
                    style={{
                      fontSize: 15,
                      fontWeight: active ? 700 : 600,
                      color: active ? surface.primary : surface.textSecondary,
                    }}
                  >
                    {item.label}
                  </span>
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
};
