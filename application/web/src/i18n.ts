// Les textes du site, en français et en anglais. `useView` redessine l'écran quand la langue change.

import { createInstance } from "i18next";
import en from "./locales/en.json";
import fr from "./locales/fr.json";

declare module "i18next" {
  interface CustomTypeOptions { resources: { translation: typeof fr } }
}

export const LANGUAGES = { fr: "Français", en: "English" } as const;
export type Language = keyof typeof LANGUAGES;
export const isLanguage = (text: string): text is Language => text in LANGUAGES;

/** La langue du navigateur si nous l'avons, sinon le français. */
export const browserLanguage = (preferred: readonly string[] = navigator.languages): Language =>
  preferred.map((tag) => tag.toLowerCase().split("-")[0]!).find(isLanguage) ?? "fr";

const i18n = createInstance();
i18n.on("languageChanged", (language) => { document.documentElement.lang = language; });
void i18n.init({
  lng: browserLanguage(), fallbackLng: "fr", initAsync: false, interpolation: { escapeValue: false },
  resources: { fr: { translation: fr }, en: { translation: en } },
});

export const { t } = i18n;
export const language = () => i18n.language as Language;
/** Pour les dates, les nombres et la dictée. */
export const region = () => ({ fr: "fr-FR", en: "en-GB" })[language()];

export function setLanguage(wanted: Language) {
  if (wanted !== language()) void i18n.changeLanguage(wanted);
}

/** Un refus du serveur, en clair, ou rien si son code n'est pas prévu. */
export const refusal = (code: string | null) => (i18n.exists(`error_${code}`) ? t(`error_${code}` as "error_ADMINISTRATOR_ONLY") : null);
