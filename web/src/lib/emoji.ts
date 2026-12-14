/** Emoji to choose from for a staple (any other works too, typed or pasted). */
export const STAPLE_EMOJI = [
  '🥛', '🧀', '🥚', '🧈', '🍦', '🍞', '🥐', '🫓', '🍝', '🍚', '🌾', '🥣', '🍬', '🧂', '🫙', '🍯',
  '🫒', '🍶', '🥫', '🌶️', '☕', '🫖', '🧃', '🍷', '🍺', '💧', '🍎', '🍌', '🍋', '🍊', '🍓', '🥑',
  '🧅', '🧄', '🥔', '🥕', '🥦', '🥬', '🍄', '🌿', '🥩', '🍗', '🥓', '🐟', '🍫', '🍪', '🥜', '🧊',
  '🧻', '🧼', '🧽', '🧴', '🪥', '🔋', '💡', '🐱', '🐶', '🍼', '🎁', '🛒',
];

/** Whether text is a short emoji (one symbol, maybe with a variation or skin tone). */
export function isEmoji(text: string): boolean {
  const t = text.trim();
  return !!t && [...t].length <= 4 && /\p{Extended_Pictographic}/u.test(t);
}
