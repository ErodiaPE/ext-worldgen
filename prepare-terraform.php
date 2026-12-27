<?php

/*
 * Builds mappings.tsv for the embedded TerraformGenerator engine (Java 1.21.11 -> Bedrock network ID hashes).
 *
 * php prepare-terraform.php <blocks-java.json> <geyser blocks.nbt> <geyser biomes.json> <mappings.tsv>
 *
 * blocks-java.json: PrismarineJS minecraft-data pc/1.21.11/blocks.json
 * blocks.nbt, biomes.json: GeyserMC/mappings at 2f0a8da
 */

declare(strict_types=1);

use pocketmine\data\bedrock\BedrockDataFiles;
use pocketmine\data\bedrock\block\BlockStateData;
use pocketmine\nbt\BigEndianNbtSerializer;
use pocketmine\nbt\tag\CompoundTag;
use pocketmine\network\mcpe\convert\BlockStateDictionary;
use pocketmine\utils\Filesystem;
use pocketmine\utils\Utils;
use pocketmine\world\format\io\GlobalBlockStateHandlers;

require (getenv('POCKETMINE_PATH') ?: __DIR__ . '/PocketMine-MP') . '/vendor/autoload.php';

const STATE_COUNT = 29671;
const BIOME_COUNT = 65;
const NAME_PATTERN = '/^minecraft:[a-z0-9_]+$/D';

function fail(string $message) : never{
	fwrite(STDERR, $message . PHP_EOL);
	exit(1);
}

/** @return mixed[] */
function readJson(string $path) : array{
	$data = json_decode(Filesystem::fileGetContents($path), true, flags: JSON_THROW_ON_ERROR);
	return is_array($data) ? $data : fail("$path: expected a JSON array or object");
}

/**
 * @param mixed[] $blocks PrismarineJS blocks
 * @return array<int, string> Java state ID => BlockData.getAsString()
 */
function javaStates(array $blocks) : array{
	$result = [];
	foreach($blocks as $block){
		if(!is_array($block) || !is_string($block["name"] ?? null) || !is_array($block["states"] ?? null) ||
			!is_int($block["minStateId"] ?? null) || !is_int($block["maxStateId"] ?? null)){
			fail("Invalid Java block definition");
		}
		$name = "minecraft:" . $block["name"];
		preg_match(NAME_PATTERN, $name) === 1 || fail("Invalid Java block name $name");

		//the last property changes fastest; booleans are ordered true, false
		$combinations = [[]];
		foreach($block["states"] as $property){
			if(!is_array($property) || !is_string($property["name"] ?? null)){
				fail("$name: invalid property");
			}
			$values = ($property["type"] ?? null) === "bool" ? ["true", "false"] : ($property["values"] ?? []);
			if(!is_array($values) || count($values) !== ($property["num_values"] ?? null) || count($values) * count($combinations) > STATE_COUNT){
				fail("$name: bad value count for property " . $property["name"]);
			}
			$next = [];
			foreach($combinations as $combination){
				foreach($values as $value){
					if(!is_string($value)){
						fail("$name: expected a string property value");
					}
					$next[] = [...$combination, $property["name"] . "=" . $value];
				}
			}
			$combinations = $next;
		}

		$min = $block["minStateId"];
		count($combinations) === $block["maxStateId"] - $min + 1 || fail("$name: state count doesn't match minStateId/maxStateId");
		foreach($combinations as $offset => $properties){
			!isset($result[$min + $offset]) || fail("Duplicate Java state ID " . ($min + $offset));
			$result[$min + $offset] = $name . (count($properties) === 0 ? "" : "[" . implode(",", $properties) . "]");
		}
	}
	ksort($result);
	array_keys($result) === range(0, STATE_COUNT - 1) || fail("Expected Java state IDs 0.." . (STATE_COUNT - 1) . ", got " . count($result) . " states");

	return $result;
}

if(!isset($argv) || count($argv) !== 5){
	fail("Usage: php prepare-terraform.php <blocks-java.json> <blocks.nbt> <biomes.json> <mappings.tsv>");
}
[, $javaPath, $nbtPath, $biomesPath, $outputPath] = $argv;

$java = javaStates(readJson($javaPath));

$nbt = gzdecode(Filesystem::fileGetContents($nbtPath));
$nbt !== false || fail("$nbtPath: not a gzip file");
$list = (new BigEndianNbtSerializer())->read($nbt)->mustGetCompoundTag()->getListTag("bedrock_mappings") ??
	fail("$nbtPath: missing bedrock_mappings list");
$mappings = array_values($list->getValue());
count($mappings) === STATE_COUNT || fail("$nbtPath: expected " . STATE_COUNT . " entries, got " . count($mappings));

$dictionary = BlockStateDictionary::loadFromString(
	Filesystem::fileGetContents(BedrockDataFiles::CANONICAL_BLOCK_STATES_NBT),
	Filesystem::fileGetContents(BedrockDataFiles::BLOCK_STATE_META_MAP_JSON),
	true
);
$upgrader = GlobalBlockStateHandlers::getUpgrader()->getBlockStateUpgrader();

$lines = [];
foreach($java as $javaId => $javaState){
	$entry = $mappings[$javaId];
	$entry instanceof CompoundTag || fail("$nbtPath: entry $javaId is not a compound");

	$name = $entry->getString("bedrock_identifier", explode("[", substr($javaState, strlen("minecraft:")), 2)[0]);
	if(!str_contains($name, ":")){
		$name = "minecraft:$name";
	}
	$source = BlockStateData::current($name, $entry->getCompoundTag("state")?->getValue() ?? []);
	// Geyser's states carry no version. Apply same-version upgrade schemas before looking up the current palette.
	$upgraded = $upgrader->upgrade($source);

	$hash = $dictionary->lookupStateIdFromData($upgraded);
	if($hash === null){
		fail("Java state $javaId ($javaState) maps to an unknown Bedrock state: " . $upgraded->toNbt()->toString());
	}
	$lines[] = "B\t$javaState\t" . ($hash & 0xffffffff);
}

$biomes = readJson($biomesPath);
count($biomes) === BIOME_COUNT || fail("$biomesPath: expected " . BIOME_COUNT . " biomes, got " . count($biomes));
$knownBiomeIds = readJson(BedrockDataFiles::BIOME_ID_MAP_JSON);
foreach(Utils::promoteKeys($biomes) as $name => $biome){
	preg_match(NAME_PATTERN, (string) $name) === 1 || fail("Invalid biome name $name");
	$id = is_array($biome) ? ($biome["bedrock_id"] ?? null) : null;
	(is_int($id) && in_array($id, $knownBiomeIds, true)) || fail("Biome $name: unknown Bedrock biome ID " . var_export($id, true));
	$lines[] = "M\t$name\t$id";
}

//self-check: the key format the plugin looks up
foreach(["minecraft:air", "minecraft:stone", "minecraft:grass_block[snowy=false]"] as $expected){
	in_array($expected, $java, true) || fail("Self-check failed: $expected not generated");
}

Filesystem::safeFilePutContents($outputPath, implode("\n", $lines) . "\n");
echo "Wrote " . STATE_COUNT . " block states and " . BIOME_COUNT . " biomes to $outputPath, 0 errors\n";
