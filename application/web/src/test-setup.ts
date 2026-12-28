import "fake-indexeddb/auto";

// Ce que jsdom n'a pas
Object.assign(HTMLDialogElement.prototype, { showModal(this: HTMLDialogElement) { this.open = true; } });
Object.defineProperty(navigator, "locks", { value: { request: (_: string, action: () => unknown) => action() } });
Object.assign(globalThis, {
  scrollTo: () => {},
  EventSource: class { static CLOSED = 2; readyState = 1; close() {} },
});
