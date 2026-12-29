import { requireOptionalNativeModule } from 'expo-modules-core';

export type AppInfo = {
  packageName: string;
  label: string;
};

type BlurRecentsNative = {
  enable(): void;
  disable(): void;
  isEnabled(): boolean;
  setIntensity(value: number): void;
  getIntensity(): number;
  getInstalledApps(): AppInfo[];
  getSelectedApps(): string[];
  setSelectedApps(packages: string[]): void;
  isAccessibilityEnabled(): boolean;
  openAccessibilitySettings(): void;
  getDiagLog(): string;
  clearDiagLog(): void;
  getDiagInfo(): DiagInfo;
  copyText(text: string): boolean;
  shareText(title: string, text: string): boolean;
};

export type DiagInfo = {
  appVersion: string;
  androidRelease: string;
  sdk: number;
  serviceEnabled: boolean;
  canTakeScreenshot: boolean;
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

export function getInstalledApps(): AppInfo[] {
  return Native?.getInstalledApps() ?? [];
}

export function getSelectedApps(): string[] {
  return Native?.getSelectedApps() ?? [];
}

export function setSelectedApps(packages: string[]): void {
  Native?.setSelectedApps(packages);
}

export function isAccessibilityEnabled(): boolean {
  return Native?.isAccessibilityEnabled() ?? false;
}

export function openAccessibilitySettings(): void {
  Native?.openAccessibilitySettings();
}

// ---- Layar Diagnostik ----

export function getDiagLog(): string {
  return Native?.getDiagLog() ?? '';
}

export function clearDiagLog(): void {
  Native?.clearDiagLog();
}

export function getDiagInfo(): DiagInfo {
  return (
    Native?.getDiagInfo() ?? {
      appVersion: '?',
      androidRelease: '?',
      sdk: 0,
      serviceEnabled: false,
      canTakeScreenshot: false,
    }
  );
}

export function copyText(text: string): boolean {
  return Native?.copyText(text) ?? false;
}

export function shareText(title: string, text: string): boolean {
  return Native?.shareText(title, text) ?? false;
}
