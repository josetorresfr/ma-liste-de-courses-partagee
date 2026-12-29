import { useState } from "react";
import licenses from "../../android/app/src/main/assets/licenses.txt?raw";
import { allowAlerts, allowLocation, canLocate, deleteAccount, online, signOut, speak, useView, wantLocation } from "./engine";
import { LANGUAGES, language, region, t, type Language } from "./i18n";
import { isAdministrator, type Me } from "./library";
import { MAX_NAME } from "./texts";
import { AskName, Confirm, Dialog, goBack, Menu, Page, useWork } from "./ui";

export function HouseholdPage({ me }: { me: Me }) {
  const household = me.household!;
  const administrator = isAdministrator(me);
  const { busy, error, work } = useWork();
  const [asking, setAsking] = useState<{ what: "rename" | "promote" | "remove" | "leave"; id?: string } | null>(null);
  const [code, setCode] = useState<string | null>(null);
  const close = () => setAsking(null);
  const chosen = household.members.find((m) => m.id === asking?.id);
  return (
    <Page title={t("household")} back={goBack}>
      <div className="form">
        {error}
        <div className="line"><h2>{household.name}</h2>
          {administrator && <button type="button" className="text" onClick={() => setAsking({ what: "rename" })}>{t("rename")}</button>}</div>
        <ul className="rows">
          {household.members.map((m) => (
            <li className="line" key={m.id}>
              <span className="words"><span>{m.id === me.id ? t("you", { name: m.first_name }) : m.first_name}</span>{m.administrator && <span className="muted">{t("administrator")}</span>}</span>
              {administrator && m.id !== me.id && <Menu label={t("actionsOn", { name: m.first_name })} actions={[
                [t("makeAdministrator"), () => setAsking({ what: "promote", id: m.id })],
                [t("removeMember"), () => setAsking({ what: "remove", id: m.id })],
              ]} />}
            </li>
          ))}
        </ul>
        {administrator
          ? <button type="button" className="primary" disabled={busy} onClick={() => void work(async () => setCode((await online<{ code: string }>("POST", "/household/invitations")).code))}>{t("invite")}</button>
          : <p className="muted">{t("inviteAdministrator")}</p>}
        <button type="button" className="outlined" disabled={busy} onClick={() => setAsking({ what: "leave" })}>{t("leave")}</button>
      </div>
      {code && <Invitation code={code} close={() => setCode(null)} />}
      {asking?.what === "rename" && <AskName title={t("renameHousehold")} action={t("rename")} max={MAX_NAME} start={household.name} close={close}
        named={(name) => void work(() => online("PATCH", "/household", { name }))} />}
      {asking?.what === "promote" && chosen && <Confirm title={t("promoteTitle", { name: chosen.first_name })} text={t("promoteText")} action={t("promote")}
        close={close} confirmed={() => void work(() => online("PUT", "/household/administrator", { member_id: chosen.id }))} />}
      {asking?.what === "remove" && chosen && <Confirm title={t("removeTitle", { name: chosen.first_name })} action={t("remove")}
        text={t("removeText")}
        close={close} confirmed={() => void work(() => online("DELETE", `/household/members/${chosen.id}`))} />}
      {asking?.what === "leave" && <Confirm title={t("leaveTitle")} action={t("leaveAction")}
        text={t("leaveText")}
        close={close} confirmed={() => void work(() => online("DELETE", `/household/members/${me.id}`))} />}
    </Page>
  );
}

function Invitation({ code, close }: { code: string; close: () => void }) {
  const [copied, setCopied] = useState(false);
  const text = t("invitationMessage", { address: location.origin, code });
  return (
    <Dialog title={t("invitationCode")} close={close} actions={<>
      <button type="button" className="text" onClick={close}>{t("close")}</button>
      <button type="button" className="text" onClick={() => void navigator.clipboard.writeText(text).then(() => setCopied(true))}>{t(copied ? "copied" : "copyMessage")}</button>
      {"share" in navigator && <button type="button" className="text" onClick={() => void navigator.share({ text }).catch(() => {})}>{t("share")}</button>}
    </>}><p className="code">{code}</p><p>{t("invitationValidity")}</p></Dialog>
  );
}

function Toggle({ title, detail, on, disabled, change }: { title: string; detail?: string; on: boolean; disabled?: boolean; change: (on: boolean) => void }) {
  return (
    <label className="line switch">
      <span className="words"><span>{title}</span>{detail && <span className="muted">{detail}</span>}</span>
      <input type="checkbox" role="switch" checked={on} disabled={disabled} onChange={(e) => change(e.target.checked)} />
    </label>
  );
}

/** Couper la localisation (MAG-11), ou l'autoriser après un refus. */
function LocationSettings() {
  const { state: { choices }, directory } = useView();
  const [refused, setRefused] = useState(false);
  return <>
    <Toggle title={t("locationSetting")} detail={t("locationSettingHint")}
      on={choices.location} change={(on) => void wantLocation(on)} />
    {choices.location && !canLocate && <p className="muted">{t("locationMissing")}</p>}
    {choices.location && canLocate && !choices.locationAccepted && <>
      <p className="muted">{t(refused ? "locationRefused" : "locationNotAllowed")}</p>
      <button type="button" className="outlined" onClick={() => void allowLocation(true).then(() => setRefused(true))}>{t("locationAllow")}</button>
    </>}
    <p className="muted">{directory ? t("storesKnown", { number: directory.places.length.toLocaleString(region()) }) : t("storesMissing")}</p>
  </>;
}

/** Chaque type se coupe à part (NOT-6). Le choix vaut pour tous les appareils de la personne. */
function AlertSettings({ me }: { me: Me }) {
  const { permission, pushKey } = useView();
  const { busy, error, work } = useWork();
  const kinds = ["lists", "items", "purchases"] as const;
  return <>
    <h2>{t("alertsHeading")}</h2>
    {error}
    {kinds.map((key) => <Toggle key={key} title={t(`alerts_${key}`)} on={me.notifications[key]} disabled={busy}
      change={(on) => void work(() => online("PATCH", "/me/notifications", { [key]: on }))} />)}
    {permission === null && <p className="muted">{t("alertsMissing")}</p>}
    {permission !== null && !pushKey && <p className="muted">{t("alertsServer")}</p>}
    {pushKey && permission === "denied" && <p className="muted">{t("alertsBlocked")}</p>}
    {pushKey && permission === "default" && <button type="button" className="outlined" onClick={() => void allowAlerts(true)}>{t("alertsAllow")}</button>}
  </>;
}

/** Avant la demande du navigateur (NOT-8). */
export function AlertIntroduction() {
  const { state, permission, pushKey } = useView();
  if (!pushKey || permission !== "default" || state.choices.alertsExplained) return null;
  return (
    <Dialog title={t("alertsTitle")} firm close={() => void allowAlerts(false)} actions={<>
      <button type="button" className="text" onClick={() => void allowAlerts(false)}>{t("noThanks")}</button>
      <button type="button" className="text" onClick={() => void allowAlerts(true)}>{t("continue")}</button>
    </>}>
      <p>{t("alertsText")}</p>
    </Dialog>
  );
}

/** La langue suit le compte, donc tous les appareils. Avant la connexion, elle ne vaut que pour ce navigateur. */
export const LanguageChoice = ({ choose = speak }: { choose?: (language: Language) => Promise<unknown> }) => (
  <div className="languages" role="group" aria-label={t("language")}>
    {(Object.keys(LANGUAGES) as Language[]).map((l) => (
      <button type="button" key={l} lang={l} aria-pressed={l === language()} onClick={() => void choose(l)}>{LANGUAGES[l]}</button>
    ))}
  </div>
);

/** Le logo de Google Play, pour reconnaître l'application Android : elle se télécharge pourtant ici, hors du Play Store. */
const PlayLogo = () => (
  <svg viewBox="0 0 24 24" aria-hidden="true">
    <path fill="#4285f4" d="M1.337.924a1.486 1.486 0 0 0-.112.568v21.017c0 .217.045.419.124.6l11.155-11.087z" />
    <path fill="#ea4335" d="M13.544 10.989l3.258-3.238L3.45.195a1.466 1.466 0 0 0-.946-.179z" />
    <path fill="#34a853" d="M13.544 13.056l-11 10.933c.298.036.612-.016.906-.183l13.324-7.54z" />
    <path fill="#fbbc04" d="M22.018 13.298l-3.919 2.218-3.515-3.493 3.543-3.521 3.891 2.202a1.49 1.49 0 0 1 0 2.594z" />
  </svg>
);

export function Settings({ me }: { me: Me }) {
  const { state } = useView();
  const { busy, error, work } = useWork();
  const [asking, setAsking] = useState<"out" | "delete" | "legal" | null>(null);
  const close = () => setAsking(null);
  const waiting = state.waiting.length;
  return (
    <Page title={t("settings")} back={goBack}>
      <div className="form">
        {error}
        <h2>{me.first_name}</h2>
        {isAdministrator(me) && <p>{t("administratorOf", { name: me.household!.name })}</p>}
        <p className="muted">{t("nameHint")}</p>
        <hr /><h2>{t("language")}</h2><LanguageChoice choose={(l) => work(() => speak(l))} />
        <hr /><LocationSettings />
        <hr /><AlertSettings me={me} />
        <hr />
        <a className="download" href={`/application/?lang=${language()}`}>
          <PlayLogo />
          <span className="words"><strong>{t("installAndroid")}</strong><span>{t("installAndroidHint")}</span></span>
        </a>
        <hr />
        <button type="button" className="outlined" disabled={busy} onClick={() => setAsking("out")}>{t("signOut")}</button>
        <button type="button" className="text danger" disabled={busy} onClick={() => setAsking("delete")}>{t("deleteAccount")}</button>
        <hr /><p className="muted">{t("version", { version: __VERSION__ })}</p>
        <button type="button" className="text" onClick={() => setAsking("legal")}>{t("licences")}</button>
      </div>
      {asking === "out" && <Confirm title={t("signOutTitle")} action={t("signOut")} close={close} confirmed={() => void work(signOut)}
        text={waiting === 0 ? t("signOutSafe") : t("signOutWaiting", { count: waiting })} />}
      {asking === "delete" && <Confirm title={t("deleteAccountTitle")} action={t("delete")} close={close} confirmed={() => void work(deleteAccount)}
        text={t("deleteAccountText")} />}
      {asking === "legal" && <Dialog title={t("licences")} close={close} actions={<button type="button" className="text" onClick={close}>{t("close")}</button>}>
        <pre>{`${t("reactLicence")}\n\n${licenses}`}</pre></Dialog>}
    </Page>
  );
}
