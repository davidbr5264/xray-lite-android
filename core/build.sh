#!/usr/bin/env bash
# Builds app/libs/xcore.aar. Needs the Go version in go.mod, a JDK and ANDROID_NDK_HOME.
set -euo pipefail
cd "$(dirname "$0")"

cp go.mod go.mod.orig
trap 'mv go.mod.orig go.mod' EXIT

go mod tidy
go test -count=1 .    # config.go against Xray's own loader, on unmodified Xray

# A writable copy of Xray with the protocol registry replaced.
xray=$(go list -m -f '{{.Dir}}' github.com/xtls/xray-core)
rm -rf build && mkdir build
cp -r "$xray" build/xray
chmod -R u+w build/xray
cp _override/*.go build/xray/core/
go mod edit -replace "github.com/xtls/xray-core=./build/xray"
go test -count=1 -ldflags=-checklinkname=0 .    # the trimmed core still matches and starts

mobile=$(go list -m -f '{{.Version}}' golang.org/x/mobile)
go install "golang.org/x/mobile/cmd/gomobile@$mobile" "golang.org/x/mobile/cmd/gobind@$mobile"
export PATH="$(go env GOPATH)/bin:$PATH"
mkdir -p ../app/libs
gomobile bind -target=android/arm,android/arm64 -androidapi 26 -trimpath \
  -ldflags='-s -w -buildid= -checklinkname=0' -o ../app/libs/xcore.aar .
