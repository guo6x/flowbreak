const BACKGROUND_STABILITY_MANUFACTURERS = ['vivo', 'iqoo'] as const;

export const UNSUPPORTED_DEVICE_MESSAGE = '这台设备暂不支持自动拦截';
export const UNSUPPORTED_DEVICE_DETAIL =
  '系统可能暂停后台计时。回到首页可以试用自动提醒，到时发通知，不会拦截应用。';

export function requiresUnsupportedOemFailClosed(manufacturer?: string): boolean {
  const normalized = (manufacturer || '').trim().toLowerCase();
  return BACKGROUND_STABILITY_MANUFACTURERS.some(brand => normalized.includes(brand));
}

/**
 * OriginOS can freeze a monitoring process that has a foreground service
 * unless the owner allows background high-power operation. Keep this list
 * narrow until another OEM has device evidence for the same failure mode.
 */
export function requiresBackgroundStabilityPermission(manufacturer?: string): boolean {
  const normalized = (manufacturer || '').trim().toLowerCase();
  return BACKGROUND_STABILITY_MANUFACTURERS.some(brand => normalized.includes(brand));
}
