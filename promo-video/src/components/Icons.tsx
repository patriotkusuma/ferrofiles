import React from 'react';

interface IconProps {
  size?: number;
  color?: string;
}

export const MenuIcon: React.FC<IconProps> = ({size = 20, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="none">
    <path
      d="M4 7h16M4 12h16M4 17h16"
      stroke={color}
      strokeWidth={2.2}
      strokeLinecap="round"
    />
  </svg>
);

export const PaletteIcon: React.FC<IconProps> = ({size = 20, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M12 3a9 9 0 0 0 0 18c1.1 0 2-.9 2-2 0-.5-.2-1-.5-1.3-.3-.4-.5-.8-.5-1.3 0-1.1.9-2 2-2h2.4c3 0 5.6-2.5 5.6-5.5C23 5.8 18 3 12 3Zm-5.5 9a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3Zm3-4a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3Zm5 0a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3Zm3 4a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3Z" />
  </svg>
);

export const SearchIcon: React.FC<IconProps> = ({size = 18, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="none">
    <circle cx="11" cy="11" r="7" stroke={color} strokeWidth={2.2} />
    <path d="m20 20-3.8-3.8" stroke={color} strokeWidth={2.2} strokeLinecap="round" />
  </svg>
);

export const FolderIcon: React.FC<IconProps> = ({size = 20, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M10 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2Z" />
  </svg>
);

export const GalleryIcon: React.FC<IconProps> = ({size = 20, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M21 19V5c0-1.1-.9-2-2-2H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2ZM8.5 13.5l2.5 3.01L14.5 12l4.5 6H5l3.5-4.5Z" />
  </svg>
);

export const CleanerIcon: React.FC<IconProps> = ({size = 20, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M19.36 2.72 20.78 4.14l-5.36 5.36 2.12 2.12-1.41 1.41-2.12-2.12-5.66 5.66-4.24-4.24 5.66-5.66-2.12-2.12 1.41-1.41 2.12 2.12 5.36-5.36a1.5 1.5 0 0 1 2.82 0ZM4 20h16v2H4v-2Z" />
  </svg>
);

export const StoragePieIcon: React.FC<IconProps> = ({size = 20, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M11 2v9h9a9 9 0 1 1-9-9Zm2 0a9 9 0 0 1 9 9h-9V2Z" />
  </svg>
);

export const GridIcon: React.FC<IconProps> = ({size = 18, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M3 3h8v8H3V3Zm10 0h8v8h-8V3ZM3 13h8v8H3v-8Zm10 0h8v8h-8v-8Z" />
  </svg>
);

export const ListIcon: React.FC<IconProps> = ({size = 18, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="none">
    <path
      d="M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01"
      stroke={color}
      strokeWidth={2.4}
      strokeLinecap="round"
    />
  </svg>
);

export const LockIcon: React.FC<IconProps> = ({size = 20, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M18 8h-1V6c0-2.76-2.24-5-5-5S7 3.24 7 6v2H6c-1.1 0-2 .9-2 2v10c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V10c0-1.1-.9-2-2-2Zm-6 9c-1.1 0-2-.9-2-2s.9-2 2-2 2 .9 2 2-.9 2-2 2Zm3.1-9H8.9V6c0-1.71 1.39-3.1 3.1-3.1 1.71 0 3.1 1.39 3.1 3.1v2Z" />
  </svg>
);

export const CloudIcon: React.FC<IconProps> = ({size = 20, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M19.35 10.04A7.49 7.49 0 0 0 12 4C9.11 4 6.6 5.64 5.35 8.04A5.994 5.994 0 0 0 0 14c0 3.31 2.69 6 6 6h13c2.76 0 5-2.24 5-5 0-2.64-2.05-4.78-4.65-4.96Z" />
  </svg>
);

export const ArchiveZipIcon: React.FC<IconProps> = ({size = 20, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M20 6h-8l-2-2H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2Zm-2 6h-2v2h2v2h-2v2h-2v-2h2v-2h-2v-2h2v-2h-2V8h2v2h2v2Z" />
  </svg>
);

export const PlayIcon: React.FC<IconProps> = ({size = 22, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M8 5.14v13.72a1 1 0 0 0 1.52.85l11-6.86a1 1 0 0 0 0-1.7l-11-6.86A1 1 0 0 0 8 5.14Z" />
  </svg>
);

export const PauseIcon: React.FC<IconProps> = ({size = 22, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M6 5h4v14H6V5Zm8 0h4v14h-4V5Z" />
  </svg>
);

export const PipIcon: React.FC<IconProps> = ({size = 18, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M19 7h-8v6h8V7Zm2-4H3c-1.1 0-2 .9-2 2v14c0 1.1.9 1.98 2 1.98h18c1.1 0 2-.88 2-1.98V5c0-1.1-.9-2-2-2Zm0 16.01H3V4.98h18v14.03Z" />
  </svg>
);

export const ZoomInIcon: React.FC<IconProps> = ({size = 20, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="none">
    <circle cx="10.5" cy="10.5" r="6.5" stroke={color} strokeWidth={2.2} />
    <path
      d="M10.5 7.5v6M7.5 10.5h6M15.4 15.4 20 20"
      stroke={color}
      strokeWidth={2.2}
      strokeLinecap="round"
    />
  </svg>
);

export const SparkleAutoIcon: React.FC<IconProps> = ({size = 20, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M11 2 13.4 8.6 20 11l-6.6 2.4L11 20l-2.4-6.6L2 11l6.6-2.4L11 2Zm8 12 1.1 2.9L23 18l-2.9 1.1L19 22l-1.1-2.9L15 18l2.9-1.1L19 14Z" />
  </svg>
);

export const BluetoothIcon: React.FC<IconProps> = ({size = 16, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="none">
    <path
      d="m6.5 6.5 11 11L12 22V2l5.5 4.5-11 11"
      stroke={color}
      strokeWidth={2.1}
      strokeLinecap="round"
      strokeLinejoin="round"
    />
  </svg>
);

export const HotspotIcon: React.FC<IconProps> = ({size = 16, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="none">
    <circle cx="12" cy="13" r="2" fill={color} />
    <path
      d="M8.5 16.5a5 5 0 0 1 7-7m-9.9 9.9a9 9 0 0 1 12.8-12.8M15.5 16.5a5 5 0 0 0-7-7"
      stroke={color}
      strokeWidth={2}
      strokeLinecap="round"
    />
  </svg>
);

export const GlobeIcon: React.FC<IconProps> = ({size = 16, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="none">
    <circle cx="12" cy="12" r="9" stroke={color} strokeWidth={2} />
    <path
      d="M3.6 9h16.8M3.6 15h16.8M12 3a13.5 13.5 0 0 1 0 18M12 3a13.5 13.5 0 0 0 0 18"
      stroke={color}
      strokeWidth={1.8}
    />
  </svg>
);

export const GithubIcon: React.FC<IconProps> = ({size = 24, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M12 2A10 10 0 0 0 8.84 21.5c.5.08.66-.22.66-.48v-1.7c-2.73.6-3.31-1.31-3.31-1.31-.45-1.14-1.1-1.45-1.1-1.45-.9-.61.07-.6.07-.6 1 .07 1.52 1.02 1.52 1.02.88 1.51 2.32 1.07 2.89.82.09-.64.35-1.08.63-1.33-2.18-.25-4.47-1.09-4.47-4.85 0-1.07.38-1.95 1.01-2.64-.1-.25-.44-1.25.1-2.6 0 0 .82-.26 2.7 1.01a9.4 9.4 0 0 1 4.92 0c1.88-1.27 2.7-1.01 2.7-1.01.54 1.35.2 2.35.1 2.6.63.69 1.01 1.57 1.01 2.64 0 3.77-2.3 4.6-4.49 4.84.36.31.67.91.67 1.84v2.73c0 .27.16.57.67.48A10 10 0 0 0 12 2Z" />
  </svg>
);

export const SmartphoneIcon: React.FC<IconProps> = ({size = 16, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M17 1H7c-1.1 0-2 .9-2 2v18c0 1.1.9 2 2 2h10c1.1 0 2-.9 2-2V3c0-1.1-.9-2-2-2Zm0 18H7V5h10v14Z" />
  </svg>
);

export const SdCardIcon: React.FC<IconProps> = ({size = 16, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M18 2h-8L4.02 8 4 20c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2Zm-6 6h-2V4h2v4Zm3 0h-2V4h2v4Zm3 0h-2V4h2v4Z" />
  </svg>
);

export const CheckCircleIcon: React.FC<IconProps> = ({size = 18, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20Zm-1.2 14.3-3.8-3.8 1.4-1.4 2.4 2.4 5.4-5.4 1.4 1.4-6.8 6.8Z" />
  </svg>
);

export const CompressIcon: React.FC<IconProps> = ({size = 20, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="none">
    <path
      d="M4 9h16M4 15h16M12 3v4m0 0-2.5-2.5M12 7l2.5-2.5M12 21v-4m0 0-2.5 2.5M12 17l2.5 2.5"
      stroke={color}
      strokeWidth={2.2}
      strokeLinecap="round"
      strokeLinejoin="round"
    />
  </svg>
);

export const ConvertIcon: React.FC<IconProps> = ({size = 20, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="none">
    <path
      d="M7 7h11l-3-3m3 3-3 3M17 17H6l3 3m-3-3 3-3"
      stroke={color}
      strokeWidth={2.2}
      strokeLinecap="round"
      strokeLinejoin="round"
    />
  </svg>
);

export const WifiDropIcon: React.FC<IconProps> = ({size = 20, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill="none">
    <circle cx="12" cy="14" r="2.1" fill={color} />
    <path
      d="M8.5 17.5a5 5 0 0 1 0-7m7 0a5 5 0 0 1 0 7M5.5 20a9.2 9.2 0 0 1 0-12m13 0a9.2 9.2 0 0 1 0 12"
      stroke={color}
      strokeWidth={2}
      strokeLinecap="round"
    />
  </svg>
);

export const ShieldCheckIcon: React.FC<IconProps> = ({size = 18, color = 'currentColor'}) => (
  <svg width={size} height={size} viewBox="0 0 24 24" fill={color}>
    <path d="M12 2 4 5.5v6.1c0 5.1 3.4 9.8 8 10.9 4.6-1.1 8-5.8 8-10.9V5.5L12 2Zm-1.1 13.6-3.4-3.4 1.4-1.4 2 2 4.6-4.6 1.4 1.4-6 6Z" />
  </svg>
);
