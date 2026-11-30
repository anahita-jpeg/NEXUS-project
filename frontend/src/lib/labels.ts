/* Human labels for backend enum values, so raw identifiers like "EDITOR" or "MD" never reach the screen. */

export const ROLE_LABELS: Record<string, string> = { OWNER: "Owner", EDITOR: "Editor", VIEWER: "Viewer" };

export const FILE_TYPE_LABELS: Record<string, string> = { PDF: "PDF", DOCX: "Word", TXT: "Text", MD: "Markdown" };

export function roleLabel(role: string) {
  return ROLE_LABELS[role] ?? role;
}

export function fileTypeLabel(type: string) {
  return FILE_TYPE_LABELS[type] ?? type;
}
