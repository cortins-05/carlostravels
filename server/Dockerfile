# Base images are pinned by digest; see docs/servidor.md for how to update them.
FROM --platform=$BUILDPLATFORM golang:1.27.5-alpine@sha256:8a75a689dd0c842764e6df05ff6d8a06fd2c2824f3668352f747bef28e6b39fa AS build
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download && go mod verify
COPY main.go ./
COPY internal ./internal
ARG TARGETOS
ARG TARGETARCH
RUN CGO_ENABLED=0 GOOS=$TARGETOS GOARCH=$TARGETARCH go build -trimpath -ldflags="-s -w" -o /out/carlos-server . \
 && mkdir /out/data

FROM gcr.io/distroless/static-debian13:nonroot@sha256:8ce6dd87e9823c5b48dcfb2c8604714ccb351ce59607327bcc4957448da279b5
COPY --from=build /out/carlos-server /carlos-server
COPY --from=build --chown=65532:65532 /out/data /data
ENV CARLOS_DATA_DIR=/data CARLOS_ADDR=:8080
USER 65532:65532
EXPOSE 8080
VOLUME /data
HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --start-interval=2s CMD ["/carlos-server", "healthcheck"]
ENTRYPOINT ["/carlos-server"]
CMD ["serve"]
