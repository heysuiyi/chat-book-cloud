export const THEME_STORAGE_KEY = "chat_book_admin_theme";

export const themeOptions = [
  { value: "linear", label: "冷色现代", subtitle: "冷灰底色与靛蓝强调色" },
  { value: "reading", label: "暖纸阅读", subtitle: "暖白纸面与陶土强调色" },
  { value: "glassmorphism", label: "玻璃", subtitle: "轻透的面板与背景" },
  { value: "charcoal", label: "深色", subtitle: "深灰背景与高对比文字" },
  { value: "playful", label: "活力", subtitle: "明亮的配色与圆角" },
  { value: "minimal", label: "极简", subtitle: "黑白灰配色与细边框" },
] as const;

export type ThemeOption = (typeof themeOptions)[number];
export type ThemeName = ThemeOption["value"];

export const DEFAULT_THEME: ThemeName = "linear";

const themeNameSet = new Set<ThemeName>(themeOptions.map((option) => option.value));

export function isThemeName(value: string | null | undefined): value is ThemeName {
  if (!value) {
    return false;
  }

  return themeNameSet.has(value as ThemeName);
}
