# FlashForge web image: the production build of the frontend behind nginx, which passes /api on to the backend, so
# that the browser sees one origin (ADR-012). Build: docker build -t flashforge-web frontend

FROM node:26.15.1-alpine AS build
WORKDIR /build
# Dependencies first, so that source changes do not invalidate their layer.
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY index.html vite.config.ts tsconfig*.json ./
COPY src src
RUN npm run build

# Runs as an unprivileged user and listens on 8080.
FROM nginxinc/nginx-unprivileged:1.30.6-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /build/dist /usr/share/nginx/html
EXPOSE 8080
HEALTHCHECK --interval=5s --timeout=3s --retries=12 CMD ["wget", "-q", "-O", "/dev/null", "http://127.0.0.1:8080/"]
