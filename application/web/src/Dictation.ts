// Écoute une phrase, et une seule : le navigateur reconnaît sa fin et rend le texte (ART-8). Rien n'est enregistré
// ici ; selon le navigateur, le son passe par son propre service de reconnaissance.

import { useEffect, useRef, useState } from "react";
import { region, t } from "./i18n";
import { dictated } from "./texts";

interface Recognition extends EventTarget {
  lang: string; interimResults: boolean; start(): void; abort(): void;
  onstart: (() => void) | null; onend: (() => void) | null; onerror: ((e: { error: string }) => void) | null;
  onresult: ((e: { results: ArrayLike<ArrayLike<{ transcript: string }> & { isFinal: boolean }> }) => void) | null;
}
const scope = globalThis as { SpeechRecognition?: new () => Recognition; webkitSpeechRecognition?: new () => Recognition };

/** Ce qui empêche une dictée, en clair (ART-9, HLG-7). */
const ERRORS = {
  "no-speech": "dictationNothing",
  network: "dictationNetwork",
  "not-allowed": "dictationMicrophone",
  "service-not-allowed": "dictationForbidden",
  "audio-capture": "dictationNoMicrophone",
  "language-not-supported": "dictationLanguage",
} as const;

export function useDictation(heard: (text: string) => void, failed: (text: string) => void) {
  const Engine = scope.SpeechRecognition ?? scope.webkitSpeechRecognition;
  const [state, setState] = useState<{ ready: boolean; partial: string } | null>(null);
  const engine = useRef<Recognition | null>(null);

  function stop() {
    const old = engine.current;
    engine.current = null;
    old?.abort();
    setState(null);
  }

  function start() {
    if (!Engine) return;
    const mine = new Engine();
    engine.current = mine;
    mine.lang = region();
    mine.interimResults = true;
    let text = "";
    let error: string | null = null;
    setState({ ready: false, partial: "" });
    mine.onstart = () => { if (engine.current === mine) setState({ ready: true, partial: "" }); };
    mine.onresult = ({ results }) => {
      if (engine.current !== mine) return;
      text = Array.from(results, (r) => r[0]?.transcript ?? "").join(" ");
      setState({ ready: true, partial: text });
    };
    mine.onerror = (e) => { error = e.error; };
    mine.onend = () => {
      if (engine.current !== mine) return; // Écoute annulée
      engine.current = null;
      setState(null);
      const name = dictated(text);
      if (error) failed(t(error in ERRORS ? ERRORS[error as keyof typeof ERRORS] : "dictationFailed"));
      else if (name) heard(name);
      else failed(t("dictationNothing"));
    };
    mine.start();
  }

  // Quitter l'écran ou l'onglet arrête l'écoute (ART-8)
  useEffect(() => {
    const hidden = () => { if (document.hidden) stop(); };
    document.addEventListener("visibilitychange", hidden);
    return () => {
      document.removeEventListener("visibilitychange", hidden);
      stop();
    };
  }, []);

  return { available: Boolean(Engine), listening: state !== null, ready: state?.ready ?? false, partial: state?.partial ?? "", toggle: () => (state ? stop() : start()) };
}
