# Starts the backend against the local Postgres container from the
# docker-compose.yml at the repo root, instead of a live Neon branch.
# Run `docker compose up -d` first. See run-local.ps1 for the Neon-backed path.
# Mapped to host port 5435 (not 5432) to avoid colliding with a native
# Postgres install already using 5432 on this machine.

$env:SPRING_DATASOURCE_URL = "jdbc:postgresql://localhost:5435/ghost_protocol"
$env:SPRING_DATASOURCE_USERNAME = "ghost_protocol"
$env:SPRING_DATASOURCE_PASSWORD = "ghost_protocol"

. (Join-Path $PSScriptRoot "load-env.ps1")

mvn -f (Join-Path $PSScriptRoot "pom.xml") spring-boot:run "-Dspring-boot.run.profiles=local"
