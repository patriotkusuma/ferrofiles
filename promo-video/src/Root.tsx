import React from 'react';
import {Composition} from 'remotion';
import {FerroFilesShowcase} from './FerroFilesShowcase';
import {CANVAS_HEIGHT, CANVAS_WIDTH, FPS, TOTAL_FRAMES} from './theme';

export const RemotionRoot: React.FC = () => {
  return (
    <Composition
      id="FerroFilesShowcase"
      component={FerroFilesShowcase}
      durationInFrames={TOTAL_FRAMES}
      fps={FPS}
      width={CANVAS_WIDTH}
      height={CANVAS_HEIGHT}
    />
  );
};
