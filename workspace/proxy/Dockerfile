FROM debian:bookworm-slim
RUN apt-get update && apt-get install -y --no-install-recommends squid ca-certificates \
    && rm -rf /var/lib/apt/lists/*
USER proxy
WORKDIR /tmp
# Trusted backend supplies a fixed per-operation config, non-root user and bounded lifetime.
ENTRYPOINT ["/usr/sbin/squid", "-N"]
