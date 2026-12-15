import React from 'react';

interface BrandLogoProps {
  size?: number;
  showWordmark?: boolean;
}

export const BrandLogo: React.FC<BrandLogoProps> = ({ size = 36, showWordmark = true }) => {
  return (
    <div className="inline-flex items-center gap-3 shrink-0" dir="ltr">
      <svg
        width={size}
        height={size}
        viewBox="0 0 48 48"
        fill="none"
        xmlns="http://www.w3.org/2000/svg"
        aria-hidden="true"
        className="shrink-0"
      >
        <rect x="2" y="2" width="44" height="44" rx="12" fill="#0F172A" />
        {/* Isometric Forge Prism */}
        <path d="M24 10L37 17.5V30.5L24 38L11 30.5V17.5L24 10Z" stroke="#2563EB" strokeWidth="2.2" />
        <path d="M24 10L37 17.5L24 25L11 17.5L24 10Z" fill="#EA580C" />
        <path d="M24 25L37 17.5V30.5L24 38V25Z" fill="#2563EB" fillOpacity="0.9" />
        <path d="M11 17.5L24 25V38L11 30.5V17.5Z" fill="#7C3AED" fillOpacity="0.88" />
        <circle cx="24" cy="24.5" r="3.2" fill="#FFFFFF" />
      </svg>
      {showWordmark && (
        <span className="font-display font-extrabold tracking-tight text-slate-900 whitespace-nowrap shrink-0 text-base">
          GAMEFORGE <span className="text-[#EA580C]">AI STUDIO</span>
        </span>
      )}
    </div>
  );
};
