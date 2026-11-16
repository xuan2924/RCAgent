# Data-plane image only. Never mount Docker Socket or backend credentials here.
FROM python:3.13-slim-bookworm
RUN apt-get update && apt-get install -y --no-install-recommends coreutils util-linux \
    && rm -rf /var/lib/apt/lists/* \
    && mkdir -p /opt/rcagent /materials /artifacts \
    && chown 65532:65532 /materials /artifacts \
    && chmod 0700 /materials /artifacts
COPY files.py seed.py /opt/rcagent/
RUN chmod 0555 /opt/rcagent/files.py /opt/rcagent/seed.py
# Only the fixed timeout/setpriv supervisor starts as root. Untrusted code has no capabilities.
USER 0:0
ENTRYPOINT ["timeout", "--signal=KILL", "30s", "setpriv", "--reuid=65532", "--regid=65532", "--clear-groups", "--inh-caps=-all", "--ambient-caps=-all", "--bounding-set=-all", "--no-new-privs", "python3", "-I", "/opt/rcagent/files.py"]
