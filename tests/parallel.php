<?php
/** Run once with 1 worker and once with several workers in separate processes. */
declare(strict_types=1);

use pmmp\thread\Thread;

final class GenerateForest extends Thread{
	// Include a dungeon and a badlands well. Both randomize blocks while
	// iterating a layout, so a fresh JVM must also agree on these chunks.
	private const STRUCTURES = [[-92, -39], [-9, -93]];

	public static function chunkCount(): int{
		return 36 + count(self::STRUCTURES);
	}

	public string $result = "";

	public function __construct(private int $offset, private int $workers){}

	public function run(): void{
		$chunks = [];
		$count = self::chunkCount();
		for($i = $this->offset; $i < $count; $i += $this->workers){
			// Reverse the submission order on the parallel run. The two
			// processes never share computed decorations or plugin state.
			$index = $this->workers === 1 ? $i : $count - 1 - $i;
			[$x, $z] = $index < 36 ? [-15 + $index % 6, 19 + intdiv($index, 6)] : self::STRUCTURES[$index - 36];
			$frame = erodia_worldgen_chunk("terraform", 236621124415672384, true, $x, $z);
			$chunks[$index] = hash("sha256", $frame);
		}
		$this->result = json_encode($chunks, JSON_THROW_ON_ERROR);
	}
}

$workers = (int) $argv[1];
$threads = $chunks = [];
for($i = 0; $i < $workers; ++$i){
	$thread = new GenerateForest($i, $workers);
	$threads[] = $thread;
	$thread->start(Thread::INHERIT_NONE);
}
foreach($threads as $thread){
	$thread->join();
	$chunks += json_decode($thread->result, true, flags: JSON_THROW_ON_ERROR);
}
if(count($chunks) !== GenerateForest::chunkCount()){
	throw new RuntimeException("Incomplete forest");
}
ksort($chunks);
echo implode("\n", $chunks), "\n";

// Reach the same bog through different terrain. The river and the bog use
// different noise frequencies under the same upstream cache key.
if($workers === 1){
	foreach([[0, 0], [-8, 25], [-92, -39], [-9, -93], [20, 3], [69, 0], [512, -256], [-1024, 1024], [314, 246], [-27, 61], [101, -12]] as [$x, $z]){
		erodia_worldgen_chunk("terraform", -1, false, $x, $z);
	}
}
foreach([256, 257] as $x){
	echo hash("sha256", erodia_worldgen_chunk("terraform", -1, false, $x, 256)), "\n";
}
