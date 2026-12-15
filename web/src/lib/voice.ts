// Adding by voice: the browser's own speech recognition (Chrome, Edge,
// Safari), in the browser's language. The Android app has its own.

type Recognition = {
  lang: string; interimResults: boolean; maxAlternatives: number;
  onresult: ((e: { results: { 0: { transcript: string } }[] }) => void) | null;
  onerror: ((e: { error: string }) => void) | null;
  onend: (() => void) | null;
  start(): void; stop(): void;
};

function recognitionClass(): (new () => Recognition) | null {
  const w = window as unknown as { SpeechRecognition?: new () => Recognition; webkitSpeechRecognition?: new () => Recognition };
  return w.SpeechRecognition ?? w.webkitSpeechRecognition ?? null;
}

export const canListen = () => recognitionClass() !== null;

/** Listens once; calls onText with what was said. Returns a function that stops listening. */
export function listen(onText: (text: string) => void, onError: (why: string) => void, onEnd: () => void): () => void {
  const Rec = recognitionClass();
  if (!Rec) {
    onError("This browser can't listen. Try Chrome, Edge or Safari, or the Android app.");
    onEnd();
    return () => {};
  }
  const r = new Rec();
  r.lang = navigator.language || 'en';
  r.interimResults = false;
  r.maxAlternatives = 1;
  r.onresult = (e) => onText(e.results[0][0].transcript);
  r.onerror = (e) => {
    if (e.error === 'not-allowed' || e.error === 'service-not-allowed') onError('Allow the microphone for this page to add by voice.');
    else if (e.error !== 'no-speech' && e.error !== 'aborted') onError("Didn't catch that. Try again.");
  };
  r.onend = onEnd;
  r.start();
  return () => r.stop();
}

/**
 * "Milk, eggs and two loaves of bread" → ["Milk", "eggs", "two loaves of bread"]:
 * one item per comma or "and" (in the languages Hearth speaks).
 */
export function spokenItems(text: string): string[] {
  return text
    .split(/,|;|\s+(?:and|und|e|et|y|en|plus)\s+/i)
    .map((s) => s.trim().replace(/[.!?]+$/, ''))
    .filter(Boolean);
}
