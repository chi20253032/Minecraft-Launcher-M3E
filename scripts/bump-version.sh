#!/usr/bin/env bash
# Usage: scripts/bump-version.sh 1.1.0        -> sets appVersion, commits, tags v1.1.0
#        scripts/bump-version.sh 1.2.0-beta.1 -> a pre-release (beta channel)
# Then push the branch and the tag: git push && git push origin v<version>
set -euo pipefail
version="${1:?usage: $0 <version>}"
if ! [[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.]+)?$ ]]; then
  echo "version must look like 1.2.3 or 1.2.3-beta.1" >&2; exit 1
fi
cd "$(dirname "$0")/.."
# MSI needs a numeric x.y.z; the pre-release suffix is only in the tag and the in-app version.
sed -i.bak -E "s/^appVersion=.*/appVersion=${version}/" gradle.properties && rm gradle.properties.bak
git add gradle.properties
git commit -m "Release v${version}"
git tag -a "v${version}" -m "M3E Launcher ${version}"
echo "Tagged v${version}. Now run: git push && git push origin v${version}"
