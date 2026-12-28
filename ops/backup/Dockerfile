FROM restic/restic:0.17.3 AS restic
USER 0
RUN cp "$(command -v restic)" /restic-tool
FROM rclone/rclone:1.68.2 AS rclone
USER 0
RUN cp "$(command -v rclone)" /rclone-tool
FROM mongo:7.0.16
COPY --from=restic /restic-tool /usr/local/bin/restic
COPY --from=rclone /rclone-tool /usr/local/bin/rclone
WORKDIR /opt/backup
COPY database.js vault.sh exercise.sh fixtures.js ./
RUN mongodump --version && mongorestore --version && mongosh --version && restic version && rclone version
ENTRYPOINT ["bash", "/opt/backup/vault.sh"]
