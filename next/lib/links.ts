export const basePath = process.env.NEXT_PUBLIC_BASE_PATH ?? "";
export const repository = "https://github.com/wrestle-R/widgets";
export const latestApk = `${repository}/releases/latest/download/widgets.apk`;
export const issueForm = `${repository}/issues/new?template=widget-idea.yml`;

export const themeStorageKey = "widgets-site-theme";

export function withBase(assetPath: string): string {
  return `${basePath}${assetPath}`;
}
