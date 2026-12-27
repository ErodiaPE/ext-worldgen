#!/bin/sh
# Builds build/worldgen.so for PHP ZTS on Linux x86_64. BEDROCK_ONLY=1 omits TerraformGenerator.
set -eu
cd -- "$(dirname -- "$0")"

[ "$(uname -sm)" = "Linux x86_64" ] || { echo "Linux x86_64 required" >&2; exit 1; }
php=$(php-config --php-binary)
[ "$("$php" -r 'echo (int) PHP_ZTS;')" = 1 ] || { echo "php-config must belong to a ZTS PHP" >&2; exit 1; }
includes=$(php-config --includes)

sources=php/worldgen.c
if [ "${BEDROCK_ONLY:-0}" != 1 ]; then
	[ -f "${JAVA_HOME:-}/include/jni.h" ] || { echo "JAVA_HOME must point to a Java 21 JDK (or set BEDROCK_ONLY=1)" >&2; exit 1; }
	sources="$sources php/terraform.c"
fi

go mod download
module=$(go list -m -f '{{.Dir}}' github.com/helix-bedrock/worldgen)

mkdir -p extension/registry build
for table in block_palette.nbt block_types.json block_light.json block_translucency.json biomes.json; do
	# -f: the module cache is read-only and so are earlier copies.
	cp -f -- "$module/overworld/testdata/$table" extension/registry/
done

CGO_ENABLED=1 go build -buildmode=c-archive -tags erodia -trimpath -o build/backend.a ./extension

# $includes and $sources are intentionally word-split.
set -- $includes
if [ "${BEDROCK_ONLY:-0}" != 1 ]; then
	set -- "$@" -DEWG_TERRAFORM "-I$JAVA_HOME/include" "-I$JAVA_HOME/include/linux"
fi
# nodelete: the Go runtime cannot be unloaded.
cc -O2 -fPIC -shared "$@" $sources build/backend.a -Wl,-z,nodelete -o build/worldgen.so -ldl -lpthread -lm
echo "Built $PWD/build/worldgen.so"
