/** A file's size, for people: "84 MB". */
export function fileSize(bytes = 0): string {
  const mb = bytes / 1e6;
  if (mb < 1) return 'under 1 MB';
  return mb < 1000 ? `${Math.round(mb)} MB` : `${(mb / 1000).toFixed(1)} GB`;
}
