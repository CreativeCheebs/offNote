# Single static binary on scratch: no toolchain or package pulls at deploy
# time. The Linux binary is cross-compiled on the build machine
# (GOOS=linux CGO_ENABLED=0) and shipped over with this file.
FROM scratch
COPY offnote-web /offnote-web
EXPOSE 8080
# All state lives in SQLite under /data (mounted from the host).
ENV OFFNOTE_DATA=/data OFFNOTE_ADDR=:8080
ENTRYPOINT ["/offnote-web"]
