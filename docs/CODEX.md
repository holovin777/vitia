# Codex Cloud and release workflow

## Create the cloud environment
In ChatGPT web/desktop select Codex, Work in > Cloud, Select environment > Create environment (or Settings > Codex Cloud > Environments). Connect GitHub, select holovin777/vitia, then Get started. Name the environment VitiaCraft. Ask for JDK 25, Maven 3.9+, Bash and `mvn -B -ntp clean verify`. Keep access private (Only me), allow dependency downloads from Maven Central and the PaperMC Maven repository, and do not supply production SSH or server credentials. Review setup output and Publish. The published environment can be selected in the Codex mobile app experience within ChatGPT.

Start each new coding task from main in a fresh task branch. Attach a sanitized diagnostic report to the task if supported; otherwise paste its relevant sections. Ask Codex to read AGENTS.md, identify root causes, implement a focused change, run verification, and prepare a pull request. Review the diff and merge only after CI passes. A new task has a separate workspace; commit or open a PR to retain important changes.

## Build and production release
The Verify Vitia workflow runs on pushes, pull requests, or manual dispatch. Successful builds upload a versioned JAR and SHA-256 checksum. To publish an approved production version, first merge the reviewed source into main, then open Actions > Verify Vitia > Run workflow on main. Check publish_production, enter the exact Maven version, and run. The job builds the exact triggering commit and publishes a release tagged production-vVERSION only if verification succeeds. A production environment can require your review; configure this before enabling unattended server polling. No release is published by ordinary pushes or pull requests.

Production deployment is deliberately separate from Codex. The server may poll the latest explicitly published production release over HTTPS, using no GitHub credentials or SSH private keys in Codex. The helper script validates the version, checksum and plugin descriptor, backs up the old JAR and Vitia data, restarts minecraft, checks the startup log and attempts rollback on failure. It refuses to run if Minecraft runs as root, the working directory is invalid, or the plugin JAR is ambiguous. It does not back up or undo world changes; keep regular independent world backups.

## Server setup (one time, owner only)
Do not enable the timer until the server account and build/release behavior have been checked. From the server inspect:

```bash
systemctl show minecraft -p User -p Group -p WorkingDirectory
systemctl status minecraft --no-pager
```

A blank User or root means the service must first be migrated to an unprivileged account. The service account needs write permission in its own plugins directory. The server needs Bash, Python 3, curl, util-linux (flock, runuser), and systemd. Review scripts/deploy-production.sh and the two unit files from a trusted reviewed commit. Install them as root-owned files in /usr/local/sbin and /etc/systemd/system, respectively. Do not execute freshly downloaded scripts as root without review.

```bash
install -o root -g root -m 755 scripts/deploy-production.sh /usr/local/sbin/vitia-deploy-production
install -o root -g root -m 644 scripts/vitia-deploy.service /etc/systemd/system/
install -o root -g root -m 644 scripts/vitia-deploy.timer /etc/systemd/system/
systemctl daemon-reload
# Only after owner has approved the production release and server checks:
systemctl start vitia-deploy.service
journalctl -u vitia-deploy.service -n 100 --no-pager
# Enable periodic checks only after the manual test succeeds:
systemctl enable --now vitia-deploy.timer
```

Stop automatic polling with `systemctl disable --now vitia-deploy.timer`. A failed version is recorded under /var/lib/vitia-deploy; inspect its backup and logs before removing the failure marker or retrying. Only strictly newer production versions are installed automatically. Rollbacks to older versions require owner intervention.

If a non-production release is marked latest, polling does nothing. Do not publish the same version twice; use a new version for a new build.
