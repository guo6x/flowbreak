import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";
import { webviewStyles } from "./scripts/webview-styles";
import { landscapes } from "./scripts/landscapes";

export default defineConfig({
  plugins: [tailwindcss(), react(), webviewStyles(), landscapes(), {
    // Keep development HMR working. The packaged app loads its own files
    // from Capacitor's local origin and never needs a network connection.
    name: "flowbreak-local-resources",
    apply: "build",
    transformIndexHtml() {
      return [{
        tag: "meta" as const,
        injectTo: "head-prepend" as const,
        attrs: {
          "http-equiv": "Content-Security-Policy",
          content: "default-src 'self'; connect-src 'none'; img-src 'self' data: blob:; font-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; object-src 'none'; frame-src 'none'; base-uri 'none'; form-action 'none'",
        },
      }];
    },
  }],
  build: { target: "chrome83" },
  server: {
    host: true,
    port: 5173,
  },
});
