<?php
/** Run once with 1 worker and once with several workers in separate processes. */
declare(strict_types=1);

use pmmp\thread\Thread;

final class GenerateForest extends Thread{
	public string $result = "";

	public function __construct(private int $offset, private int $workers){}

	public function run(): void{
		$chunks = [];
		for($i = $this->offset; $i < 36; $i += $this->workers){
			// Reverse the submission order on the parallel run. The two
			// processes never share computed decorations or plugin state.
			$index = $this->workers === 1 ? $i : 35 - $i;
			$x = -15 + $index % 6;
			$z = 19 + intdiv($index, 6);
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
if(count($chunks) !== 36){
	throw new RuntimeException("Incomplete forest");
}
ksort($chunks);
echo implode("\n", $chunks), "\n";
