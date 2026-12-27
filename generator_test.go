package worldgen

import (
	"bytes"
	"crypto/sha256"
	"encoding/binary"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

const testSeed = 236621124415672384

func dataDir(t *testing.T) string {
	t.Helper()
	out, err := exec.Command("go", "list", "-m", "-f", "{{.Dir}}", "github.com/helix-bedrock/worldgen").Output()
	if dir := strings.TrimSpace(string(out)); err == nil && dir != "" {
		return filepath.Join(dir, "overworld", "testdata")
	}
	if dir := os.Getenv("WORLDGEN_DATA"); dir != "" {
		return dir
	}
	t.Fatalf("worldgen module dir not found and WORLDGEN_DATA unset: %v", err)
	return ""
}

// These digests come from the primary block layer in BDS 1.26.66.1 LevelDB
// subchunks, with randomTickSpeed=0. Each state is its little-endian Bedrock
// network hash, in ascending section order and XZY order within each section.
func TestBedrockSamples(t *testing.T) {
	r, err := Load(dataDir(t))
	if err != nil {
		t.Fatal(err)
	}
	for _, sample := range []struct {
		dimension string
		x, z      int32
		sections  int
		want      string
	}{
		{"nether", 0, 0, 8, "93724f2beecb49ce6b00235ba80c6055ecc741deea57ef15dc9f1699c10945e2"},
		{"nether", 21, 3, 8, "b7f51c4672125184f15fa1714fddec8cd793cc7263aedabf3c1abdc8037bfdb2"},
		{"end", 0, 0, 16, "a0f98b5ea05cf1ace78d8f7e57f0963104621ff72c70e08a6500488490f0582b"},
		{"end", -36, -55, 16, "e6422f0719d9ffff5646ee870d1e0a27c030f19fa50935e49bb5c5a852cd4996"},
		{"end", 69, 0, 16, "5fb2039553af63283466f4f73780bd53f4a194c3fbdf84b9853da28f4cae101b"},
	} {
		t.Run(fmt.Sprintf("%s/%d/%d", sample.dimension, sample.x, sample.z), func(t *testing.T) {
			g, err := r.New(World{Dimension: sample.dimension, Seed: testSeed, Structures: true})
			if err != nil {
				t.Fatal(err)
			}
			frame := g(sample.x, sample.z)
			pos := 4
			states := make([]byte, 0, sample.sections*4096*4)
			for section := -4; section < sample.sections; section++ {
				layers := int(frame[pos])
				pos++
				start := pos
				if section >= 0 {
					for i := 0; i < 4096; i++ {
						pos = start
						states = binary.LittleEndian.AppendUint32(states, readPalette(frame, &pos, i))
					}
				} else {
					readPalette(frame, &pos, 0)
				}
				for j := 1; j <= layers; j++ {
					readPalette(frame, &pos, 0) // remaining layers and biomes
				}
			}
			if got := fmt.Sprintf("%x", sha256.Sum256(states)); got != sample.want {
				t.Fatalf("generated %s, expected BDS %s", got, sample.want)
			}
		})
	}
}

// readPalette decodes one palette at *pos and returns the value of entry i.
func readPalette(frame []byte, pos *int, i int) uint32 {
	le := binary.LittleEndian
	width, n := int(frame[*pos]), int(le.Uint16(frame[*pos+1:]))
	values := *pos + 3
	*pos = values + 4*n
	index := 0
	if width != 0 {
		perWord := 32 / width
		word := le.Uint32(frame[*pos+4*(i/perWord):])
		index = int(word >> (i % perWord * width) & (1<<width - 1))
		*pos += 4 * ((4096 + perWord - 1) / perWord)
	}
	return le.Uint32(frame[values+4*index:])
}

// blockHash reads the primary layer at chunk-local x, z and world y, walking the whole frame.
func blockHash(t *testing.T, frame []byte, x, y, z int) (hash uint32) {
	t.Helper()
	if !bytes.HasPrefix(frame, []byte("EWG1")) {
		t.Fatal("missing EWG1 magic")
	}
	pos := 4
	for base := -64; base < 320; base += 16 {
		layers := int(frame[pos])
		pos++
		if layers != 1 && layers != 2 {
			t.Fatalf("subchunk %d: %d layers", base, layers)
		}
		here := y >= base && y < base+16
		i := 0
		if here {
			i = x<<8 | z<<4 | (y - base)
		}
		for layer := 0; layer < layers; layer++ {
			if v := readPalette(frame, &pos, i); here && layer == 0 {
				hash = v
			}
		}
		readPalette(frame, &pos, 0) // biomes
	}
	if pos != len(frame) {
		t.Fatalf("frame length %d, decoded %d", len(frame), pos)
	}
	return hash
}

func TestPaletteWidths(t *testing.T) {
	// entry count -> expected bit width
	for _, c := range []struct{ n, width int }{
		{1, 0}, {2, 1}, {3, 2}, {5, 3}, {9, 4}, {17, 5}, {33, 6}, {65, 8}, {129, 8}, {257, 16}, {4096, 16},
	} {
		t.Run(fmt.Sprint(c.n), func(t *testing.T) {
			var values [4096]uint32
			for i := range values {
				values[i] = uint32(i%c.n) + 1000
			}
			out := appendPalette(nil, &values)
			if int(out[0]) != c.width {
				t.Fatalf("width %d, want %d", out[0], c.width)
			}
			for i, want := range values {
				pos := 0
				if got := readPalette(out, &pos, i); got != want || pos != len(out) {
					t.Fatalf("entry %d: got %d want %d, consumed %d of %d", i, got, want, pos, len(out))
				}
			}
		})
	}
}

func TestGenerate(t *testing.T) {
	r, err := Load(dataDir(t))
	if err != nil {
		t.Fatal(err)
	}
	name := func(t *testing.T, hash uint32) string {
		t.Helper()
		i, ok := r.blocks.ByHash(hash)
		if !ok {
			t.Fatalf("unknown block hash %d", hash)
		}
		s, _ := r.blocks.State(i)
		return s.Name
	}
	generate := func(t *testing.T, dimension string, structures bool, cx, cz int32) []byte {
		t.Helper()
		g, err := r.New(World{Dimension: dimension, Seed: testSeed, Structures: structures})
		if err != nil {
			t.Fatal(err)
		}
		first := g(cx, cz)
		if !bytes.Equal(first, g(cx, cz)) {
			t.Fatal("identical requests returned different frames")
		}
		return first
	}

	for _, c := range []struct {
		dimension string
		x, y, z   int
		block     string
	}{
		{"nether", 331, 58, 59, "minecraft:nether_brick"}, // confirmed against BDS
		{"end", 1109, 68, 8, "minecraft:end_gateway"},
		{"end", -530, 101, -877, "minecraft:chest"}, // outer island city
		{"overworld", 287, -19, 131, "minecraft:trial_spawner"},
	} {
		for _, structures := range []bool{true, false} {
			t.Run(fmt.Sprintf("%s/%s/structures=%t", c.dimension, c.block, structures), func(t *testing.T) {
				frame := generate(t, c.dimension, structures, int32(c.x>>4), int32(c.z>>4))
				got := name(t, blockHash(t, frame, c.x&15, c.y, c.z&15))
				if (got == c.block) != structures {
					t.Fatalf("block at %d,%d,%d is %s", c.x, c.y, c.z, got)
				}
			})
		}
	}

	for _, structures := range []bool{true, false} {
		t.Run(fmt.Sprintf("end island/structures=%t", structures), func(t *testing.T) {
			frame := generate(t, "end", structures, 0, 0)
			for y := 0; y < 128; y++ {
				if name(t, blockHash(t, frame, 8, y, 8)) == "minecraft:end_stone" {
					return
				}
			}
			t.Fatal("no end_stone in column 8,8 of chunk 0,0")
		})
	}
}
