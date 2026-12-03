// Timestamped Markdown bullets from Offnote become native AFFiNE list items.
// Preserve the paragraph behavior for older clients and direct CLI callers.
export function noteBlock(text) {
  const bullet = /^- (?:[01]\d|2[0-3]):[0-5]\d:[0-5]\d /.test(text);
  return {
    flavour: bullet ? 'affine:list' : 'affine:paragraph',
    type: bullet ? 'bulleted' : 'text',
    text: bullet ? text.slice(2).replace(/\n  /g, '\n') : text,
  };
}
