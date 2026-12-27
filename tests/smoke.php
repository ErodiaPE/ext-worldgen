<?php
/**
 * Smoke test for the native worldgen extension. Java is only needed with --terraform.
 *
 * php -n -d extension=<worldgen> tests/smoke.php
 * php -n -d extension=<worldgen> -d worldgen.terraform_dir=<dir> tests/smoke.php --terraform
 */
declare(strict_types=1);

const SEED = 236621124415672384;

function check(bool $ok, string $message): void{
	if(!$ok){
		fwrite(STDERR, "FAIL: $message\n");
		exit(1);
	}
}

/** Reads one palette, returning its values and the 4096 indices (XZY order). */
function palette(string $frame, int &$pos): array{
	check($pos + 3 <= strlen($frame), "truncated palette header at $pos");
	["width" => $width, "count" => $count] = unpack("Cwidth/vcount", $frame, $pos);
	$pos += 3;
	check(in_array($width, [0, 1, 2, 3, 4, 5, 6, 8, 16], true), "bad palette width $width");
	check($count >= 1 && $count <= 4096 && $count <= (1 << $width) && ($width === 0) === ($count === 1), "bad palette size $count for width $width");

	$perWord = $width === 0 ? 0 : intdiv(32, $width);
	$words = $width === 0 ? 0 : intdiv(4095, $perWord) + 1;
	check($pos + 4 * ($count + $words) <= strlen($frame), "truncated palette at $pos");
	$values = array_values(unpack("V$count", $frame, $pos));
	$pos += 4 * $count;
	if($width === 0){
		return [$values, array_fill(0, 4096, 0)];
	}

	$indices = [];
	foreach(unpack("V$words", $frame, $pos) as $word){
		for($i = 0; $i < $perWord && count($indices) < 4096; ++$i){
			$index = ($word >> ($i * $width)) & ((1 << $width) - 1);
			check($index < $count, "palette index $index out of bounds");
			$indices[] = $index;
		}
	}
	$pos += 4 * $words;
	return [$values, $indices];
}

/** Validates a whole EWG1 frame and returns the primary and biome palettes of its 24 sections. */
function decode(string $frame): array{
	check(str_starts_with($frame, "EWG1"), "missing EWG1 magic");
	$pos = 4;
	$sections = [];
	for($s = 0; $s < 24; ++$s){
		check($pos < strlen($frame), "missing section $s");
		$layers = ord($frame[$pos++]);
		check($layers === 1 || $layers === 2, "section $s has $layers layers");
		$primary = palette($frame, $pos);
		if($layers === 2){
			palette($frame, $pos);
		}
		$sections[] = ["blocks" => $primary, "biomes" => palette($frame, $pos)];
	}
	check($pos === strlen($frame), "frame has " . (strlen($frame) - $pos) . " trailing bytes");
	return $sections;
}

/** Primary layer network hash at world coordinates inside the decoded chunk. */
function hashAt(array $sections, int $x, int $y, int $z): int{
	[$values, $indices] = $sections[($y + 64) >> 4]["blocks"];
	return $values[$indices[(($x & 15) << 8) | (($z & 15) << 4) | (($y + 64) & 15)]];
}

check(function_exists("erodia_worldgen_chunk"), "worldgen extension is not loaded");

foreach([["terrain", 0], ["overworld", 1_875_000]] as [$dimension, $x]){
	try{
		erodia_worldgen_chunk($dimension, SEED, true, $x, 0);
		check(false, "no ValueError for $dimension at x=$x");
	}catch(ValueError){
	}
}

foreach([["nether", 331, 58, 59], ["end", 1109, 68, 8], ["overworld", 287, -19, 131]] as [$dimension, $x, $y, $z]){
	$hashes = [];
	foreach([true, false] as $structures){
		$frame = erodia_worldgen_chunk($dimension, SEED, $structures, $x >> 4, $z >> 4);
		check($frame === erodia_worldgen_chunk($dimension, SEED, $structures, $x >> 4, $z >> 4), "$dimension output is not repeatable");
		$hashes[] = hashAt(decode($frame), $x, $y, $z);
	}
	check($hashes[0] !== $hashes[1], "$dimension structures toggle did not change block at $x,$y,$z");
	echo "OK: $dimension\n";
}

if(in_array("--terraform", $argv, true)){
	// A cold cache and lazy tree initialization used to change the first decoration pass.
	$first = erodia_worldgen_chunk("terraform", SEED, true, 0, 0);
	check($first === erodia_worldgen_chunk("terraform", SEED, true, 0, 0), "terraform changed after warming up");
	$file = ini_get("worldgen.terraform_dir") . "/mappings.tsv";
	check(is_file($file), "set worldgen.terraform_dir: $file not found");
	$tsv = file_get_contents($file);
	// On a cold cache, the height used to round down at this shoreline.
	$shore = decode(erodia_worldgen_chunk("terraform", SEED, true, -19, 20));
	preg_match_all('/^B\tminecraft:grass_block(?:\[.*?\])?\t(\d+)\r?$/m', $tsv, $grass);
	check(in_array(hashAt($shore, -302, 61, 335), array_map(intval(...), $grass[1]), true), "shoreline height differs from cached terrain");
	// This oak grows through the west face of (-12,22). Generate the two
	// halves independently and check both the branch and its canopy.
	$east = decode(erodia_worldgen_chunk("terraform", SEED, true, -12, 22));
	$west = decode(erodia_worldgen_chunk("terraform", SEED, true, -13, 22));
	foreach([["oak_log", 77, 362], ["oak_leaves", 82, 359]] as [$type, $y, $z]){
		preg_match_all('/^B\tminecraft:' . $type . '(?:\[.*?\])?\t(\d+)\r?$/m', $tsv, $matches);
		$hashes = array_map(intval(...), $matches[1]);
		check(in_array(hashAt($west, -193, $y, $z), $hashes, true), "$type missing west of the boundary");
		check(in_array(hashAt($east, -192, $y, $z), $hashes, true), "$type missing east of the boundary");
	}
	check(preg_match('/^B\tminecraft:spawner\t(\d+)\r?$/m', $tsv, $match) === 1, "no spawner in mappings.tsv");
	$spawner = (int) $match[1];
	preg_match_all('/^M\tminecraft:(?:eroded_|wooded_)?badlands\t(\d+)\r?$/m', $tsv, $matches);
	$badlands = array_map(intval(...), $matches[1]);
	check($badlands !== [], "no badlands biome in mappings.tsv");

	$found = [];
	foreach([true, false] as $structures){
		$sections = decode(erodia_worldgen_chunk("terraform", SEED, $structures, -92, -39));
		// The encoder only lists values that occur, so palette membership is enough.
		$found[] = in_array($spawner, array_merge(...array_map(fn(array $s) => $s["blocks"][0], $sections)), true);
	}
	check($found === [true, false], "expected a spawner in chunk -92,-39 only with structures enabled");

	$sections = decode(erodia_worldgen_chunk("terraform", SEED, true, -9, -93));
	$biomes = array_merge(...array_map(fn(array $s) => $s["biomes"][0], $sections));
	check(array_intersect($biomes, $badlands) !== [], "chunk -9,-93 has no badlands biome");
	echo "OK: terraform\n";
}
