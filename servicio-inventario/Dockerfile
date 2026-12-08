# Contexto de build: la RAIZ del repositorio (necesita ../proto). Ver docker-compose.yml.
FROM golang:1.22-bookworm AS build
RUN apt-get update && apt-get install -y --no-install-recommends protobuf-compiler \
    && rm -rf /var/lib/apt/lists/*
RUN go install google.golang.org/protobuf/cmd/protoc-gen-go@v1.34.2 \
    && go install google.golang.org/grpc/cmd/protoc-gen-go-grpc@v1.4.0
ENV PATH="/go/bin:${PATH}"
WORKDIR /src
COPY servicio-inventario/ ./
COPY proto/ ./proto/
# El servidor gRPC se GENERA a partir del contrato .proto
RUN mkdir -p gen/inventariopb \
    && protoc -I proto \
       --go_out=gen/inventariopb --go_opt=paths=source_relative \
       --go-grpc_out=gen/inventariopb --go-grpc_opt=paths=source_relative \
       proto/inventario.proto
RUN go mod tidy && CGO_ENABLED=0 go build -o /out/inventario .

FROM alpine:3.20
RUN adduser -D -u 1001 app
COPY --from=build /out/inventario /usr/local/bin/inventario
USER app
EXPOSE 8081 9090
ENTRYPOINT ["inventario"]
