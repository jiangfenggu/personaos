# MinIO now distributes this community release as source. Build the fixed official
# release instead of relying on an obsolete or unavailable prebuilt registry tag.
FROM public.ecr.aws/docker/library/golang:1.24.8-bookworm AS build
ENV CGO_ENABLED=0 GOBIN=/out GOMAXPROCS=2 GODEBUG=http2client=0
# Keep verified module downloads across transient registry failures. HTTP/1 avoids
# proxy resets of long HTTP/2 streams; Go's checksum database remains enabled.
RUN --mount=type=cache,target=/go/pkg/mod --mount=type=cache,target=/root/.cache/go-build \
    go install -v github.com/minio/minio@RELEASE.2025-10-15T17-29-55Z
FROM python:3.12-slim
RUN groupadd --gid 10001 minio \
    && useradd --uid 10001 --gid minio --create-home minio && mkdir /data && chown minio:minio /data
COPY --from=build /out/minio /usr/local/bin/minio
USER 10001:10001
EXPOSE 9000 9001
ENTRYPOINT ["minio"]
CMD ["server","/data","--console-address",":9001"]
