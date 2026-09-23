import type { LifeNote, NoteKind } from "@life-assistant/contracts";

export type NoteDraft = {
  kind: NoteKind;
  content: string;
  tags: string[];
  occurredAt: string;
};

export const NOTE_KIND_OPTIONS: Array<{ value: NoteKind; label: string }> = [
  { value: "life", label: "生活" },
  { value: "diary", label: "日记" },
  { value: "work", label: "工作" },
  { value: "memo", label: "备忘" }
];

export function noteKindLabel(kind: NoteKind): string {
  return NOTE_KIND_OPTIONS.find((option) => option.value === kind)?.label ?? kind;
}

export function parseNoteTags(value: string): string[] {
  const tags = value.split(/[,，]/u).map((tag) => tag.trim()).filter(Boolean);
  const seen = new Set<string>();
  return tags.filter((tag) => {
    const key = tag.toLocaleLowerCase();
    if (seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}

export function searchNotes(rows: LifeNote[], keyword: string, kind: NoteKind | "all"): LifeNote[] {
  const needle = keyword.trim().toLocaleLowerCase();
  return rows.filter((row) => kind === "all" || row.kind === kind).filter((row) => {
    if (!needle) return true;
    return row.content.toLocaleLowerCase().includes(needle) ||
      row.tags.some((tag) => tag.toLocaleLowerCase().includes(needle));
  });
}
