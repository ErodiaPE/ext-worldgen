package worldgen

import (
	"bytes"
	"encoding/binary"
	"math/bits"
	"testing"

	"github.com/helix-bedrock/worldgen/end"
	"github.com/helix-bedrock/worldgen/nether"
	"github.com/helix-bedrock/worldgen/overworld"
)

func TestEncodeMatchesReference(t *testing.T) {
	r := &Registry{hashes: []uint32{7, 42, 301}, air: 7, water: 29}
	waterlogged := func(x, y, z int) bool {
		return x == 3 && z == 8 && y >= -10 && y < 24
	}
	for _, c := range []struct {
		name        string
		bottom, top int
		flatBiomes  bool
		waterlogged func(int, int, int) bool
	}{
		{"nether", 0, nether.Height, true, nil},
		{"end", 0, end.Height, true, nil},
		{"overworld", overworld.MinY, overworld.MaxY, false, waterlogged},
	} {
		t.Run(c.name, func(t *testing.T) {
			block := func(x, y, z int) uint32 {
				if y < c.bottom || y >= c.top {
					t.Fatalf("block sampled outside dimension at y=%d", y)
				}
				if y >= 63 {
					return 0
				}
				return uint32((x + y/7 + 2*z + 64) % 3)
			}
			biome := func(x, y, z int) uint32 {
				if c.flatBiomes {
					y = 0
				}
				return uint32((x/4 + z/7 + (y+64)/7) % 9)
			}
			got := r.encode(c.bottom, c.top, block, biome, c.waterlogged, c.flatBiomes)
			want := referenceEncode(r, c.bottom, c.top, block, biome, c.waterlogged)
			if !bytes.Equal(got, want) {
				t.Fatalf("encoded chunk differs from reference (got %d bytes, want %d)", len(got), len(want))
			}
		})
	}
}

func referenceEncode(r *Registry, bottom, top int, block, biome sample, waterlogged func(int, int, int) bool) []byte {
	out := []byte("EWG1")
	for base := -64; base < 320; base += 16 {
		var terrain, biomes, water [4096]uint32
		hasWater := false
		for x := 0; x < 16; x++ {
			for z := 0; z < 16; z++ {
				for dy := 0; dy < 16; dy++ {
					y, i := base+dy, (x*16+z)*16+dy
					biomes[i] = biome(x, y, z)
					terrain[i], water[i] = r.air, r.air
					if y >= bottom && y < top {
						terrain[i] = r.hashes[block(x, y, z)]
					}
					if waterlogged != nil && waterlogged(x, y, z) {
						water[i], hasWater = r.water, true
					}
				}
			}
		}
		if hasWater {
			out = append(out, 2)
		} else {
			out = append(out, 1)
		}
		out = referencePalette(out, terrain[:])
		if hasWater {
			out = referencePalette(out, water[:])
		}
		out = referencePalette(out, biomes[:])
	}
	return out
}

func referencePalette(out []byte, values []uint32) []byte {
	ids := make(map[uint32]uint32)
	var palette []uint32
	for _, v := range values {
		if _, ok := ids[v]; !ok {
			ids[v] = uint32(len(palette))
			palette = append(palette, v)
		}
	}
	width := bits.Len(uint(len(palette) - 1))
	switch {
	case width == 7:
		width = 8
	case width > 8:
		width = 16
	}
	le := binary.LittleEndian
	out = le.AppendUint16(append(out, byte(width)), uint16(len(palette)))
	for _, v := range palette {
		out = le.AppendUint32(out, v)
	}
	if width == 0 {
		return out
	}
	perWord := 32 / width
	words := make([]uint32, (len(values)+perWord-1)/perWord)
	for i, v := range values {
		words[i/perWord] |= ids[v] << (i % perWord * width)
	}
	for _, word := range words {
		out = le.AppendUint32(out, word)
	}
	return out
}
