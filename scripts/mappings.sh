#!/bin/sh
# Run from the repository root with a matching PocketMine checkout and Composer dependencies.
set -eu
work=$(mktemp -d)
trap 'rm -f "$work/blocks-java.json" "$work/blocks.nbt" "$work/biomes.json"; rmdir "$work"' EXIT
base=https://raw.githubusercontent.com
geyser="$base/GeyserMC/mappings/2f0a8da200084688ec0919b59abf062977f50aef"
curl -fsSL --retry 3 "$base/PrismarineJS/minecraft-data/0472b895985a7be903a86dfd8ce814c1edb8d8d2/data/pc/1.21.11/blocks.json" -o "$work/blocks-java.json"
curl -fsSL --retry 3 "$geyser/blocks.nbt" -o "$work/blocks.nbt"
curl -fsSL --retry 3 "$geyser/biomes.json" -o "$work/biomes.json"
php -d memory_limit=1024M prepare-terraform.php "$work/blocks-java.json" "$work/blocks.nbt" "$work/biomes.json" mappings.tsv
