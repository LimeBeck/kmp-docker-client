#!/usr/bin/env bash
# spec://io.github.limebeck.kmp-docker-client/specs/ipc/PROP-002.md#ci.jobs
# A filtered Gradle rerun clears its task's previous XML files.
set -euo pipefail
for suite in "$@"; do
    source_dir="lib/build/test-results/$suite"
    destination="lib/build/test-results/before-rerun/$suite"
    mkdir -p "$destination"
    # Missing XML for a successful suite should fail the job.
    mv "$source_dir"/*.xml "$destination/"
done
