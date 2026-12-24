import React, { useState } from 'react';
import { Disc3 } from 'lucide-react';

interface ArtworkProps {
  src?: string;
  alt: string;
  accentColor?: string;
  accentSecondary?: string;
  className?: string;
  roundedClass?: string;
  iconSize?: number;
}

export const Artwork: React.FC<ArtworkProps> = ({
  src,
  alt,
  accentColor = '#FA233B',
  accentSecondary = '#1C1C1E',
  className = 'w-12 h-12',
  roundedClass = 'rounded-lg',
  iconSize = 20,
}) => {
  const [failed, setFailed] = useState(false);

  if (!src || failed) {
    return (
      <div
        className={`${className} ${roundedClass} relative flex shrink-0 items-center justify-center overflow-hidden border border-black/10 dark:border-white/10`}
        style={{
          background: `linear-gradient(135deg, ${accentColor} 0%, ${accentSecondary} 100%)`,
        }}
        aria-label={alt}
      >
        <Disc3 size={iconSize} className="text-white/80" />
      </div>
    );
  }

  return (
    <div
      className={`${className} ${roundedClass} relative shrink-0 overflow-hidden bg-neutral-200 dark:bg-neutral-900 border border-black/5 dark:border-white/10`}
    >
      <img
        src={src}
        alt={alt}
        referrerPolicy="no-referrer"
        onError={() => setFailed(true)}
        className="h-full w-full object-cover"
      />
    </div>
  );
};
