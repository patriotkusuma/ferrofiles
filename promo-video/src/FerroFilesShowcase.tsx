import React from 'react';
import {Audio, Sequence, interpolate, staticFile} from 'remotion';
import './fonts.css';
import {SCENE_WINDOWS, VO_TRACKS} from './theme';
import {FerroStage} from './components/FerroStage';
import {Scene1Intro} from './Scene1Intro';
import {Scene2Explorer} from './Scene2Explorer';
import {Scene3GalleryMedia} from './Scene3GalleryMedia';
import {Scene4CleanerStorage} from './Scene4CleanerStorage';
import {Scene5Outro} from './Scene5Outro';

function getBgmVolume(frame: number): number {
  let speechWeight = 0;

  for (const vo of VO_TRACKS) {
    const start = vo.from;
    const end = vo.from + vo.durationInFrames;
    const w = interpolate(
      frame,
      [start - 8, start, end, end + 12],
      [0, 1, 1, 0],
      {
        extrapolateLeft: 'clamp',
        extrapolateRight: 'clamp',
      }
    );
    if (w > speechWeight) {
      speechWeight = w;
    }
  }

  // Duck smoothly to 0.18 while VO speaks, rise to 0.36 in opening/closing pauses
  return 0.36 - speechWeight * (0.36 - 0.18);
}

export const FerroFilesShowcase: React.FC = () => {
  return (
    <FerroStage>
      {/* Background Music with Dynamic VO Ducking */}
      <Audio
        src={staticFile('audio/bgm_46s.mp3')}
        volume={(f) => getBgmVolume(f)}
      />

      {/* Five Timed Indonesian Voice-Over Segments */}
      {VO_TRACKS.map((vo) => (
        <Sequence
          key={vo.file}
          from={vo.from}
          durationInFrames={vo.durationInFrames}
        >
          <Audio src={staticFile(vo.file)} volume={1.0} />
        </Sequence>
      ))}

      <Sequence
        from={SCENE_WINDOWS.intro.start}
        durationInFrames={SCENE_WINDOWS.intro.duration}
        name="Scene1Intro"
      >
        <Scene1Intro />
      </Sequence>

      <Sequence
        from={SCENE_WINDOWS.explorer.start}
        durationInFrames={SCENE_WINDOWS.explorer.duration}
        name="Scene2Explorer"
      >
        <Scene2Explorer />
      </Sequence>

      <Sequence
        from={SCENE_WINDOWS.gallery.start}
        durationInFrames={SCENE_WINDOWS.gallery.duration}
        name="Scene3GalleryMedia"
      >
        <Scene3GalleryMedia />
      </Sequence>

      <Sequence
        from={SCENE_WINDOWS.cleanerStorage.start}
        durationInFrames={SCENE_WINDOWS.cleanerStorage.duration}
        name="Scene4CleanerStorage"
      >
        <Scene4CleanerStorage />
      </Sequence>

      <Sequence
        from={SCENE_WINDOWS.outro.start}
        durationInFrames={SCENE_WINDOWS.outro.duration}
        name="Scene5Outro"
      >
        <Scene5Outro />
      </Sequence>
    </FerroStage>
  );
};
