import { resolve } from "node:path"
import tailwindcss from "@tailwindcss/vite"
import react from "@vitejs/plugin-react"
import { defineConfig, loadEnv, type ProxyOptions } from "vite"

// https://vite.dev/config/
export default defineConfig(({ mode }) => {
  const port = loadEnv(mode, process.cwd(), "").NEXO_SYNTHETIC_PORT
  if (port && (!/^\d+$/.test(port) || Number(port) < 1 || Number(port) > 65535)) {
    throw new Error("NEXO_SYNTHETIC_PORT debe ser un puerto local válido.")
  }
  const proxy: Record<string, string | ProxyOptions> = port ? {
    "/api": {
      target: `http://127.0.0.1:${port}`,
      rewrite: path => path.replace(/^\/api/, ""),
      configure(server) {
        server.on("error", (_error, _request, response) => {
          if ("writeHead" in response && !response.headersSent) {
            response.writeHead(503)
            response.end()
          }
        })
      },
    },
  } : {}
  return {
  plugins: [react(), tailwindcss(), {
    name: "nexo-pilot-operations",
    configureServer(server) {
      server.middlewares.use("/api", (req, res, next) => {
        const path = req.url?.split("?")[0] ?? ""
        const allowed = req.method === "GET" || (req.method === "POST" && ([ "/auth/login", "/auth/logout" ].includes(path) || /^\/socios\/\d{7,8}\/asistencias$/.test(path)))
        if (!allowed || !port) {
          res.statusCode = allowed ? 503 : 405
          res.end()
          return
        }
        next()
      })
    },
  }],
  resolve: {
    alias: {
      "@": resolve(import.meta.dirname, "./src"),
    },
  },
  server: {
    host: "127.0.0.1",
    proxy,
  },
  }
})
