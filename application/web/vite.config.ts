import { createHash } from "node:crypto";
import { readdirSync, readFileSync } from "node:fs";
import react from "@vitejs/plugin-react";
import type { Plugin } from "vite";
import { defineConfig } from "vitest/config";

// `npm run dev` sert les pages ; la pile Docker locale répond pour tout le reste.
const stack = { target: "http://localhost:8096", changeOrigin: false };
const here = (file: string) => new URL(file, import.meta.url);

/** sw.js garde les fichiers de cette construction : le site s'ouvre ensuite sans réseau. */
const serviceWorker: Plugin = {
  name: "service-worker",
  apply: "build",
  enforce: "post",
  generateBundle(_, bundle) {
    const built = Object.keys(bundle).filter((name) => name.startsWith("assets/") && !name.endsWith(".map"));
    const icons = readdirSync(here("public")).filter((name) => /\.(png|webmanifest)$/.test(name));
    const files = ["/", ...[...built, ...icons].sort().map((name) => `/${name}`)];
    const version = createHash("sha256").update(JSON.stringify(files)).update(readFileSync(here("index.html"))).digest("hex").slice(0, 12);
    const source = readFileSync(here("src/sw.js"), "utf-8").replace("__FILES__", JSON.stringify(files)).replace("__VERSION__", version);
    this.emitFile({ type: "asset", fileName: "sw.js", source });
  },
};

export default defineConfig({
  plugins: [react(), serviceWorker],
  define: { __VERSION__: JSON.stringify(JSON.parse(readFileSync(here("package.json"), "utf-8")).version) },
  // Les logos, la police et les licences viennent de l'application Android
  server: { proxy: { "/webapi": stack, "/oauth2": stack, "/auth": stack, "/application": stack }, fs: { allow: ["../.."] } },
  build: { sourcemap: true },
  test: { environment: "jsdom", setupFiles: "src/test-setup.ts" },
});
