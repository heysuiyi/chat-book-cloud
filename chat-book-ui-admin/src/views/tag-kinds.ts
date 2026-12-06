export const tagKinds = [
  { value: "topic", label: "内容主题" },
  { value: "reader_task", label: "读者任务" },
  { value: "format", label: "文章体裁" },
  { value: "scene", label: "使用场景" },
  { value: "audience", label: "目标读者" },
];

const legacyKinds = [
  { value: "stack", label: "技术术语（历史）" },
  { value: "intent", label: "写作目的（历史）" },
];

export const filterTagKinds = [...tagKinds, ...legacyKinds];

export function tagKindLabel(value: string) {
  return filterTagKinds.find((kind) => kind.value === value)?.label ?? value;
}
