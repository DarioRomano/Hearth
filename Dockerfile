# Hearth: one container with the server (PocketBase) and the web app.
#   docker build -t hearth .
#   docker run -p 8090:8090 -v hearth-data:/data hearth

FROM node:24-alpine AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci
COPY web/ ./
RUN npm run build

FROM golang:1.27-alpine AS server
WORKDIR /src
COPY server/go.mod server/go.sum ./
RUN go mod download
COPY server/ ./
COPY --from=web /web/dist ./webdist
# Pure Go (no cgo), so the same Dockerfile builds for x86 and ARM NAS boxes.
RUN CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o /hearth .

# Alpine already includes CA certificates (for calls to Anthropic's API).
FROM alpine:3
RUN adduser -D -H -u 1000 hearth && mkdir /data && chown hearth /data
COPY --from=server /hearth /usr/local/bin/hearth
COPY deploy/entrypoint.sh /usr/local/bin/entrypoint.sh
VOLUME /data
EXPOSE 8090
HEALTHCHECK --interval=1m --timeout=5s CMD wget -qO- http://127.0.0.1:8090/api/health || exit 1
ENTRYPOINT ["entrypoint.sh"]
