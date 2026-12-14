export const CANVAS_WIDTH = 1080;
export const CANVAS_HEIGHT = 1920;
export const FPS = 30;
export const TOTAL_FRAMES = 1470; // 49.00s

export const SCENE_WINDOWS = {
  intro: {start: 0, duration: 264},
  explorer: {start: 254, duration: 262},
  gallery: {start: 506, duration: 277},
  toolsCleaner: {start: 773, duration: 260},
  storageShare: {start: 1023, duration: 274},
  outro: {start: 1287, duration: 183},
} as const;

export const VO_TRACKS = [
  {file: 'audio/vo_1.mp3', from: 10, durationInFrames: 250},
  {file: 'audio/vo_2.mp3', from: 266, durationInFrames: 245},
  {file: 'audio/vo_3.mp3', from: 518, durationInFrames: 260},
  {file: 'audio/vo_4.mp3', from: 785, durationInFrames: 243},
  {file: 'audio/vo_5.mp3', from: 1035, durationInFrames: 257},
  {file: 'audio/vo_6.mp3', from: 1299, durationInFrames: 104},
] as const;

export const FONT_SANS = "'Plus Jakarta Sans', -apple-system, BlinkMacSystemFont, sans-serif";
export const FONT_MONO = "'JetBrains Mono', ui-monospace, SFMono-Regular, monospace";

export const MOLTEN_STAGE = {
  bgTop: '#0B101B',
  bgMid: '#111827',
  bgBottom: '#141E30',
  moltenOrange: '#FF6B35',
  moltenOrangeSoft: '#FF8A5B',
  steelCyan: '#38BDF8',
  emerald: '#10B981',
  amber: '#FFB300',
  rose: '#E11D48',
  indigo: '#4F46E5',
  teal: '#0D9488',
  violet: '#A855F7',
  textPrimary: '#F8FAFC',
  textSecondary: '#CBD5E1',
  textMuted: '#94A3B8',
  glassBg: 'rgba(255, 255, 255, 0.09)',
  glassBgStrong: 'rgba(255, 255, 255, 0.13)',
  glassBorder: 'rgba(255, 255, 255, 0.18)',
} as const;

export type AppThemeKey = 'molten' | 'nordic' | 'cyber' | 'obsidian';

export interface AppThemePalette {
  key: AppThemeKey;
  displayName: string;
  subtitle: string;
  isDark: boolean;
  bgGradient: string;
  cardBg: string;
  cardBorder: string;
  cardSelectedBg: string;
  floatingBarBg: string;
  floatingBarBorder: string;
  pillSurface: string;
  primary: string;
  secondary: string;
  onPrimary: string;
  textPrimary: string;
  textSecondary: string;
  glowTop: string;
  glowBottom: string;
}

export const APP_THEMES: Record<AppThemeKey, AppThemePalette> = {
  molten: {
    key: 'molten',
    displayName: 'Molten Glass',
    subtitle: 'Frosted glassmorphism & ambient glow',
    isDark: true,
    bgGradient: 'linear-gradient(180deg, #0B0E17 0%, #111625 55%, #090C14 100%)',
    cardBg: 'rgba(255, 255, 255, 0.11)',
    cardBorder: 'rgba(255, 255, 255, 0.20)',
    cardSelectedBg: 'rgba(255, 107, 53, 0.22)',
    floatingBarBg: 'rgba(19, 26, 43, 0.90)',
    floatingBarBorder: 'rgba(255, 255, 255, 0.22)',
    pillSurface: 'rgba(255, 255, 255, 0.14)',
    primary: '#FF6B35',
    secondary: '#38BDF8',
    onPrimary: '#FFFFFF',
    textPrimary: '#F8FAFC',
    textSecondary: '#CBD5E1',
    glowTop: 'rgba(255, 107, 53, 0.28)',
    glowBottom: 'rgba(56, 189, 248, 0.24)',
  },
  nordic: {
    key: 'nordic',
    displayName: 'Nordic Light',
    subtitle: 'Clean minimal paper & crisp shadows',
    isDark: false,
    bgGradient: 'linear-gradient(180deg, #F5F7FA 0%, #EDF2F7 100%)',
    cardBg: '#FFFFFF',
    cardBorder: '#E2E8F0',
    cardSelectedBg: 'rgba(232, 93, 42, 0.12)',
    floatingBarBg: 'rgba(255, 255, 255, 0.96)',
    floatingBarBorder: '#E2E8F0',
    pillSurface: '#FFFFFF',
    primary: '#E85D2A',
    secondary: '#0D9488',
    onPrimary: '#FFFFFF',
    textPrimary: '#0F172A',
    textSecondary: '#475569',
    glowTop: 'rgba(232, 93, 42, 0.08)',
    glowBottom: 'rgba(13, 148, 136, 0.08)',
  },
  cyber: {
    key: 'cyber',
    displayName: 'Cyber Neon',
    subtitle: 'Electric cyan & ultraviolet glow',
    isDark: true,
    bgGradient: 'linear-gradient(180deg, #080B14 0%, #0D1224 55%, #080B14 100%)',
    cardBg: '#111629',
    cardBorder: '#232B47',
    cardSelectedBg: 'rgba(0, 229, 255, 0.18)',
    floatingBarBg: 'rgba(19, 25, 48, 0.96)',
    floatingBarBorder: 'rgba(0, 229, 255, 0.35)',
    pillSurface: '#131A33',
    primary: '#00E5FF',
    secondary: '#A855F7',
    onPrimary: '#03171F',
    textPrimary: '#F8FAFC',
    textSecondary: '#CBD5E1',
    glowTop: 'rgba(168, 85, 247, 0.24)',
    glowBottom: 'rgba(0, 229, 255, 0.20)',
  },
  obsidian: {
    key: 'obsidian',
    displayName: 'Obsidian Dark',
    subtitle: 'AMOLED Pro deep slate & molten rust',
    isDark: true,
    bgGradient: 'linear-gradient(180deg, #090C12 0%, #0B0F17 100%)',
    cardBg: '#131823',
    cardBorder: '#232B3A',
    cardSelectedBg: 'rgba(255, 107, 53, 0.20)',
    floatingBarBg: '#151B27',
    floatingBarBorder: '#232B3A',
    pillSurface: '#131823',
    primary: '#FF6B35',
    secondary: '#5EEAD4',
    onPrimary: '#FFFFFF',
    textPrimary: '#F8FAFC',
    textSecondary: '#CBD5E1',
    glowTop: 'rgba(255, 107, 53, 0.12)',
    glowBottom: 'rgba(94, 234, 212, 0.10)',
  },
};
