import { requireOptionalNativeModule } from 'expo-modules-core';

type BlurRecentsNative = {
  enable(): void;
  disable(): void;
  isEnabled(): boolean;
  setIntensity(value: number): void;
  getIntensity(): number;
};

// Null di luar Android (atau jika modul native belum ter-build)
const Native = requireOptionalNativeModule<BlurRecentsNative>('BlurRecents');

const DEFAULT_INTENSITY = 60;

export function enable(): void {
  Native?.enable();
}

export function disable(): void {
  Native?.disable();
}

export function isEnabled(): boolean {
  return Native?.isEnabled() ?? false;
}

// Nilai 0 sampai 100
export function setIntensity(value: number): void {
  Native?.setIntensity(Math.round(value));
}

export function getIntensity(): number {
  return Native?.getIntensity() ?? DEFAULT_INTENSITY;
}
