// La langue demandée par le lien du site, sinon celle du navigateur, sinon le français : comme src/i18n.ts
const asked = new URLSearchParams(location.search).get("lang");
const tags = [asked ?? "", ...navigator.languages].map((tag) => tag.toLowerCase().split("-")[0]);
if (tags.find((tag) => tag === "fr" || tag === "en") === "en") {
  document.documentElement.lang = "en";
  document.title = "Download the application – My shopping list";
}
