import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";
import { webviewStyles } from "./scripts/webview-styles";

export default defineConfig({
  plugins: [tailwindcss(), react(), webviewStyles()],
  build: { target: "chrome83" },
  server: {
    host: true,
    port: 5173,
  },
});
