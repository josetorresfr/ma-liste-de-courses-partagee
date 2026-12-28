// Les éléments communs à tous les écrans

import { useEffect, useId, useRef, useState, type ReactNode } from "react";
import { act, useView } from "./engine";
import { ApiError, Offline, SignedOut } from "./api";
import { dismiss, noticeText } from "./library";

const ICONS = {
  add: "M5 12h14M12 5v14",
  back: "m12 19-7-7 7-7M19 12H5",
  circle: "M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18z",
  close: "M18 6 6 18M6 6l12 12",
  done: "M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18zM7.5 12.5l3 3 6-6.5",
  edit: "M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497zM15 5l4 4",
  history: "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8M3 3v5h5M12 7v5l4 2",
  mic: "M12 19v3M19 10v2a7 7 0 0 1-14 0v-2M12 2a3 3 0 0 1 3 3v7a3 3 0 0 1-6 0V5a3 3 0 0 1 3-3z",
  more: "M12 5h.01M12 12h.01M12 19h.01",
  search: "m21 21-4.34-4.34M3 11a8 8 0 1 0 16 0 8 8 0 1 0-16 0",
};
export type IconName = keyof typeof ICONS;

export const Icon = ({ name }: { name: IconName }) => (
  <svg className={`icon icon-${name}`} viewBox="0 0 24 24" aria-hidden="true"><path d={ICONS[name]} /></svg>
);

export const IconButton = ({ icon, label, onClick }: { icon: IconName; label: string; onClick: () => void }) => (
  <button type="button" className="icon-button" aria-label={label} title={label} onClick={onClick}><Icon name={icon} /></button>
);

// Adresses : une par écran, pour que « Retour » et les notifications fonctionnent

const moved = new EventTarget();

export function go(path: string, replace = false) {
  if (path !== location.pathname) history[replace ? "replaceState" : "pushState"]({ inside: true }, "", path);
  moved.dispatchEvent(new Event("move"));
}
/** L'écran précédent s'il vient d'ici ; sinon, l'accueil. */
export const goBack = () => (history.state?.inside ? history.back() : go("/", true));

export function usePath() {
  const [path, setPath] = useState(location.pathname);
  useEffect(() => {
    const follow = () => {
      setPath(location.pathname);
      window.scrollTo(0, 0);
    };
    moved.addEventListener("move", follow);
    window.addEventListener("popstate", follow);
    return () => {
      moved.removeEventListener("move", follow);
      window.removeEventListener("popstate", follow);
    };
  }, []);
  return path;
}

// Ossature

export function Page({ title, back, actions, children }: { title: string; back?: () => void; actions?: ReactNode; children: ReactNode }) {
  useEffect(() => { document.title = `${title} – Ma liste de courses`; }, [title]);
  return (
    <>
      <header>
        <div className="bar">
          {back && <IconButton icon="back" label="Retour" onClick={back} />}
          <h1>{title}</h1>
          {actions}
        </div>
        <OfflineBand />
      </header>
      <main><Notices />{children}</main>
    </>
  );
}

function OfflineBand() {
  const { offline, state } = useView();
  const n = state.waiting.length;
  const waiting = n === 0 ? "" : n === 1 ? " · 1 modification en attente" : ` · ${n} modifications en attente`;
  return <div role="status" className={offline ? "offline" : ""}>{offline && `Hors ligne${waiting}`}</div>;
}

/** Ce que le serveur n'a pas pu faire (CNF-1, CNF-2, LIS-5). */
function Notices() {
  const { state } = useView();
  return state.notices.map((notice) => {
    const text = noticeText(state, notice);
    return text && (
      <div className="banner" key={notice.kind + notice.target}>
        <p>{text}</p>
        <IconButton icon="close" label="Masquer" onClick={() => void act((s) => dismiss(s, notice))} />
      </div>
    );
  });
}

export const Empty = ({ title, hint }: { title: string; hint: string }) => (
  <div className="empty"><h2>{title}</h2><p>{hint}</p></div>
);

// Fenêtres

interface DialogProps { title: string; close: () => void; children?: ReactNode; actions: ReactNode; submit?: () => void; firm?: boolean }

/** `firm` : un appui à côté ne répond pas à la place de la personne. */
export function Dialog({ title, close, children, actions, submit, firm }: DialogProps) {
  const ref = useRef<HTMLDialogElement>(null);
  const id = useId();
  useEffect(() => { ref.current?.showModal(); }, []);
  return (
    <dialog
      ref={ref} aria-labelledby={id} onCancel={(e) => { e.preventDefault(); close(); }}
      onPointerDown={(e) => { if (e.target === ref.current && !firm) close(); }}
    >
      <form onSubmit={(e) => { e.preventDefault(); submit?.(); }}>
        <h2 id={id}>{title}</h2>
        {children && <div className="body">{children}</div>}
        <div className="actions">{actions}</div>
      </form>
    </dialog>
  );
}

export function Confirm({ title, text, action, close, confirmed }: { title: string; text: string; action: string; close: () => void; confirmed: () => void }) {
  return (
    <Dialog title={title} close={close} submit={() => { close(); confirmed(); }} actions={<>
      <button type="button" className="text" onClick={close}>Annuler</button>
      <button className="text">{action}</button>
    </>}><p>{text}</p></Dialog>
  );
}

/** Demande un nom : liste ou foyer. */
export function AskName({ title, action, max, start = "", close, named }: { title: string; action: string; max: number; start?: string; close: () => void; named: (name: string) => void }) {
  const [name, setName] = useState(start);
  const go = () => {
    if (!name.trim()) return;
    close();
    named(name.trim());
  };
  return (
    <Dialog title={title} close={close} submit={go} actions={<>
      <button type="button" className="text" onClick={close}>Annuler</button>
      <button className="text" disabled={!name.trim()}>{action}</button>
    </>}><Field label="Nom" value={name} change={setName} max={max} autoFocus /></Dialog>
  );
}

export const Field = ({ label, value, change, max, autoFocus }: { label: string; value: string; change: (text: string) => void; max: number; autoFocus?: boolean }) => (
  <label className="field"><span>{label}</span>
    <input value={value} maxLength={max} autoFocus={autoFocus} autoComplete="off" onChange={(e) => change(e.target.value)} />
  </label>
);

/** Un menu « ⋮ » : le nom de chaque action et ce qu'elle fait. */
export function Menu({ label, actions }: { label: string; actions: [string, () => void][] }) {
  const [open, setOpen] = useState(false);
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!open) return;
    box.current?.querySelector<HTMLElement>("[role=menuitem]")?.focus();
    const outside = (e: Event) => { if (!box.current?.contains(e.target as Node)) setOpen(false); };
    document.addEventListener("pointerdown", outside);
    return () => document.removeEventListener("pointerdown", outside);
  }, [open]);
  function keys(e: React.KeyboardEvent) {
    const step = { ArrowDown: 1, ArrowUp: -1 }[e.key];
    if (e.key === "Escape" || e.key === "Tab") {
      setOpen(false);
      box.current?.querySelector("button")?.focus();
    } else if (step && open) {
      e.preventDefault();
      const all = [...box.current!.querySelectorAll<HTMLElement>("[role=menuitem]")];
      all[(all.indexOf(document.activeElement as HTMLElement) + step + all.length) % all.length]?.focus();
    }
  }
  return (
    <div className="menu" ref={box} onKeyDown={keys}>
      <button type="button" className="icon-button" aria-label={label} title={label} aria-haspopup="menu" aria-expanded={open} onClick={() => setOpen(!open)}>
        <Icon name="more" />
      </button>
      {open && <div role="menu" aria-label={label}>
        {actions.map(([name, action]) => (
          <button type="button" role="menuitem" key={name} onClick={() => { setOpen(false); action(); }}>{name}</button>
        ))}
      </div>}
    </div>
  );
}

// Message en bas de l'écran, avec une action

interface Toast { text: string; action?: string; run?: () => void; time?: number }
let toast: (toast: Toast | null) => void = () => {};
export const say = (next: Toast) => toast(next);

export function Toaster() {
  const [shown, setShown] = useState<Toast | null>(null);
  useEffect(() => { toast = setShown; }, []);
  useEffect(() => {
    if (!shown) return;
    const timer = setTimeout(() => setShown(null), shown.time ?? 5_000);
    return () => clearTimeout(timer);
  }, [shown]);
  return (
    <div className="toaster" role="status">
      {shown && <div className="toast">
        <span>{shown.text}</span>
        {shown.action && <button type="button" className="text" onClick={() => { setShown(null); shown.run?.(); }}>{shown.action}</button>}
      </div>}
    </div>
  );
}

// Demandes qui ont besoin du serveur tout de suite

const MESSAGES: Record<string, string> = {
  INVITATION_INVALID: "Ce code est faux, expiré ou déjà utilisé.",
  ALREADY_IN_HOUSEHOLD: "Vous appartenez déjà à un foyer.",
  HOUSEHOLDS_CLOSED: "La création de foyer est fermée. Demandez un code d'invitation.",
  ADMINISTRATOR_MUST_STAY: "Désignez d'abord un autre administrateur.",
  ADMINISTRATOR_ONLY: "Cette action est réservée à l'administrateur du foyer.",
};

export function useWork() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  async function work(action: () => Promise<unknown>) {
    if (busy) return;
    setBusy(true);
    setError(null);
    try {
      await action();
    } catch (e) {
      if (e instanceof ApiError) setError((e.code && MESSAGES[e.code]) ?? (e.status === 429 ? "Trop d'essais. Attendez une minute." : `Cette action n'a pas abouti (${e.code ?? e.status}).`));
      else if (e instanceof Offline) setError("Le serveur ne répond pas. Vérifiez votre connexion Internet.");
      else if (!(e instanceof SignedOut)) throw e;
    } finally {
      setBusy(false);
    }
  }
  return { busy, error: error && <p className="error" role="alert">{error}</p>, work };
}
