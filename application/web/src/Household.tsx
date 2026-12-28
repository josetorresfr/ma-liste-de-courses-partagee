import { useState } from "react";
import licenses from "../../android/app/src/main/assets/licenses.txt?raw";
import { allowAlerts, allowLocation, canLocate, deleteAccount, online, signOut, useView, wantLocation } from "./engine";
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
    <Page title="Foyer" back={goBack}>
      <div className="form">
        {error}
        <div className="line"><h2>{household.name}</h2>
          {administrator && <button type="button" className="text" onClick={() => setAsking({ what: "rename" })}>Renommer</button>}</div>
        <ul className="rows">
          {household.members.map((m) => (
            <li className="line" key={m.id}>
              <span className="words"><span>{m.first_name}{m.id === me.id && " (vous)"}</span>{m.administrator && <span className="muted">Administrateur</span>}</span>
              {administrator && m.id !== me.id && <Menu label={`Actions sur ${m.first_name}`} actions={[
                ["Désigner administrateur", () => setAsking({ what: "promote", id: m.id })],
                ["Retirer du foyer", () => setAsking({ what: "remove", id: m.id })],
              ]} />}
            </li>
          ))}
        </ul>
        {administrator
          ? <button type="button" className="primary" disabled={busy} onClick={() => void work(async () => setCode((await online<{ code: string }>("POST", "/household/invitations")).code))}>Inviter une personne</button>
          : <p className="muted">L'administrateur du foyer invite les nouveaux membres.</p>}
        <button type="button" className="outlined" disabled={busy} onClick={() => setAsking({ what: "leave" })}>Quitter le foyer</button>
      </div>
      {code && <Invitation code={code} close={() => setCode(null)} />}
      {asking?.what === "rename" && <AskName title="Renommer le foyer" action="Renommer" max={MAX_NAME} start={household.name} close={close}
        named={(name) => void work(() => online("PATCH", "/household", { name }))} />}
      {asking?.what === "promote" && chosen && <Confirm title={`Désigner ${chosen.first_name} ?`} text="Vous ne serez plus administrateur du foyer." action="Désigner"
        close={close} confirmed={() => void work(() => online("PUT", "/household/administrator", { member_id: chosen.id }))} />}
      {asking?.what === "remove" && chosen && <Confirm title={`Retirer ${chosen.first_name} ?`} action="Retirer"
        text="Cette personne ne verra plus les listes du foyer. Ses achats restent dans l'historique."
        close={close} confirmed={() => void work(() => online("DELETE", `/household/members/${chosen.id}`))} />}
      {asking?.what === "leave" && <Confirm title="Quitter le foyer ?" action="Quitter"
        text="Vous ne verrez plus ses listes. Pour revenir, il faudra un nouveau code d'invitation."
        close={close} confirmed={() => void work(() => online("DELETE", `/household/members/${me.id}`))} />}
    </Page>
  );
}

function Invitation({ code, close }: { code: string; close: () => void }) {
  const [copied, setCopied] = useState(false);
  const text = `Rejoignez notre liste de courses : ouvrez « Ma liste de courses », ou ${location.origin}, et saisissez le code ${code}. ` +
    "Il est valable 7 jours, pour une seule personne.";
  return (
    <Dialog title="Code d'invitation" close={close} actions={<>
      <button type="button" className="text" onClick={close}>Fermer</button>
      <button type="button" className="text" onClick={() => void navigator.clipboard.writeText(text).then(() => setCopied(true))}>{copied ? "Copié" : "Copier le message"}</button>
      {"share" in navigator && <button type="button" className="text" onClick={() => void navigator.share({ text }).catch(() => {})}>Partager</button>}
    </>}><p className="code">{code}</p><p>Valable 7 jours, pour une seule personne.</p></Dialog>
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
    <Toggle title="Reconnaître le magasin" detail="Utilise la position de cet appareil, seulement au moment d'un achat."
      on={choices.location} change={(on) => void wantLocation(on)} />
    {choices.location && !canLocate && <p className="muted">Ce navigateur ne donne pas la position : le magasin se choisit à la main.</p>}
    {choices.location && canLocate && !choices.locationAccepted && <>
      <p className="muted">{refused ? "Le navigateur refuse la position : autorisez-la pour ce site dans ses réglages, puis réessayez."
        : "La position n'est pas autorisée : le magasin se choisit à la main."}</p>
      <button type="button" className="outlined" onClick={() => void allowLocation(true).then(() => setRefused(true))}>Autoriser la position</button>
    </>}
    <p className="muted">{directory ? `${directory.places.length.toLocaleString("fr-FR")} magasins connus. © les contributeurs d'OpenStreetMap.`
      : "Le répertoire des magasins n'est pas encore reçu."}</p>
  </>;
}

/** Chaque type se coupe à part (NOT-6). Le choix vaut pour tous les appareils de la personne. */
function AlertSettings({ me }: { me: Me }) {
  const { permission, pushKey } = useView();
  const { busy, error, work } = useWork();
  const kinds = [["lists", "Crée une liste"], ["items", "Ajoute un article"], ["purchases", "Achète un article"]] as const;
  return <>
    <h2>Me prévenir quand un autre membre</h2>
    {error}
    {kinds.map(([key, title]) => <Toggle key={key} title={title} on={me.notifications[key]} disabled={busy}
      change={(on) => void work(() => online("PATCH", "/me/notifications", { [key]: on }))} />)}
    {permission === null && <p className="muted">Ce navigateur n'affiche pas de notifications. Sur iPhone, ajoutez d'abord le site à l'écran d'accueil.</p>}
    {permission !== null && !pushKey && <p className="muted">Le serveur n'envoie pas de notifications aux navigateurs.</p>}
    {pushKey && permission === "denied" && <p className="muted">Ce navigateur les bloque : autorisez les notifications pour ce site dans ses réglages.</p>}
    {pushKey && permission === "default" && <button type="button" className="outlined" onClick={() => void allowAlerts(true)}>Autoriser les notifications</button>}
  </>;
}

/** Avant la demande du navigateur (NOT-8). */
export function AlertIntroduction() {
  const { state, permission, pushKey } = useView();
  if (!pushKey || permission !== "default" || state.choices.alertsExplained) return null;
  return (
    <Dialog title="Suivre les courses du foyer ?" firm close={() => void allowAlerts(false)} actions={<>
      <button type="button" className="text" onClick={() => void allowAlerts(false)}>Non merci</button>
      <button type="button" className="text" onClick={() => void allowAlerts(true)}>Continuer</button>
    </>}>
      <p>Une notification peut vous dire qu'un membre a créé une liste, ajouté un article ou fait un achat. Chaque type se coupe
        dans les réglages. Leur texte est chiffré jusqu'à ce navigateur.</p>
    </Dialog>
  );
}

export function Settings({ me }: { me: Me }) {
  const { state } = useView();
  const { busy, error, work } = useWork();
  const [asking, setAsking] = useState<"out" | "delete" | "legal" | null>(null);
  const close = () => setAsking(null);
  const waiting = state.waiting.length;
  return (
    <Page title="Réglages" back={goBack}>
      <div className="form">
        {error}
        <h2>{me.first_name}</h2>
        <p className="muted">Votre prénom et votre identifiant se changent chez l'administrateur du serveur.</p>
        <hr /><LocationSettings />
        <hr /><AlertSettings me={me} />
        <hr /><a href="/application/">Installer l'application Android</a>
        <hr />
        <button type="button" className="outlined" disabled={busy} onClick={() => setAsking("out")}>Se déconnecter</button>
        <button type="button" className="text danger" disabled={busy} onClick={() => setAsking("delete")}>Supprimer mon compte</button>
        <hr /><p className="muted">Version {__VERSION__}</p>
        <button type="button" className="text" onClick={() => setAsking("legal")}>Licences</button>
      </div>
      {asking === "out" && <Confirm title="Se déconnecter ?" action="Se déconnecter" close={close} confirmed={() => void work(signOut)}
        text={waiting === 0 ? "Vos listes restent sur le serveur."
          : `${waiting} modification(s) pas encore envoyée(s) seront perdues. Attendez le retour du réseau pour les garder.`} />}
      {asking === "delete" && <Confirm title="Supprimer votre compte ?" action="Supprimer" close={close} confirmed={() => void work(deleteAccount)}
        text="C'est définitif. Vos articles et vos achats restent dans les listes du foyer, sous la mention « Ancien membre »." />}
      {asking === "legal" && <Dialog title="Licences" close={close} actions={<button type="button" className="text" onClick={close}>Fermer</button>}>
        <pre>{`React et React DOM : licence MIT, © Meta Platforms, Inc. et ses filiales.\n\n${licenses}`}</pre></Dialog>}
    </Page>
  );
}
