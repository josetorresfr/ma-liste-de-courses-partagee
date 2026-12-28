import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { App } from "./App";
import { start } from "./engine";
import "./index.css";

void start();
// Le site s'ouvre ensuite sans réseau. En développement, il cacherait les changements
if (import.meta.env.PROD) navigator.serviceWorker?.register("/sw.js", { updateViaCache: "none" }).catch(console.warn);
createRoot(document.getElementById("root")!).render(<StrictMode><App /></StrictMode>);
