// Les mêmes règles que l'application Android (Texts.kt)

import { language, t } from "./i18n";

export const MAX_NAME = 50;
/** Chiffres d'un code d'invitation (FOY-2). */
export const CODE_LENGTH = 4;
export const MAX_ITEM = 100;
export const MAX_QUANTITY = 20;
export const MAX_NOTE = 200;

/** Sans accents ni majuscules, pour chercher et comparer. */
export const plain = (text: string) =>
  text.toLowerCase().replaceAll("œ", "oe").replaceAll("æ", "ae").normalize("NFKD").replace(/\p{Mn}+/gu, "").trim().replace(/\s+/g, " ");

const capital = (text: string) => text.charAt(0).toLocaleUpperCase("fr") + text.slice(1);

/** Une phrase dictée devient un nom d'article : « lait demi-écrémé. » donne « Lait demi-écrémé ». */
export const dictated = (text: string) =>
  capital(text.trim().replace(/[.!?,;\s]+$/, "").replace(/\s+/g, " ")).slice(0, MAX_ITEM).trim();

/** Un de plus (ART-3) : rien devient « 2 », « 2 L » devient « 3 L », « un peu » devient « un peu + 1 ». */
export function oneMore(quantity: string | null): string {
  if (!quantity?.trim()) return "2";
  const number = /^\d{1,6}/.exec(quantity)?.[0];
  if (!number) return `${quantity} + 1`.length <= MAX_QUANTITY ? `${quantity} + 1` : quantity;
  return (Number(number) + 1 + quantity.slice(number.length)).slice(0, MAX_QUANTITY);
}

function format(options: Intl.DateTimeFormatOptions) {
  const formats = { fr: new Intl.DateTimeFormat("fr-FR", options), en: new Intl.DateTimeFormat("en-GB", options) };
  return (millis: number) => formats[language()].format(millis);
}
const HOUR = format({ hour: "2-digit", minute: "2-digit" });
const DAY = format({ day: "numeric", month: "long" });
const DAY_YEAR = format({ day: "numeric", month: "long", year: "numeric" });
const MONTH = format({ month: "long", year: "numeric" });

export const sameDay = (a: number, b: number) => new Date(a).toDateString() === new Date(b).toDateString();

export const day = (millis: number, now = Date.now()) =>
  (new Date(millis).getFullYear() === new Date(now).getFullYear() ? DAY : DAY_YEAR)(millis);

/** « 14:32 » aujourd'hui, « 24 décembre à 14:32 » avant, avec l'année si ce n'est pas la nôtre. */
export const moment = (millis: number, now = Date.now()) =>
  sameDay(millis, now) ? HOUR(millis) : t("dayAt", { day: day(millis, now), hour: HOUR(millis) });

export const month = (millis: number) => capital(MONTH(millis));
