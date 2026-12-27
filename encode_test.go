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

type encodeFixture struct {
	registry       *Registry
	bottom, top    int
	blocks, biomes []uint16
	water          []uint64
	waterlogged    func(x, y, z int) bool
	flatBiomes     bool
}

func (f encodeFixture) block(x, y, z int) uint32 {
	return uint32(f.blocks[(y-f.bottom)<<8|z<<4|x])
}

func (f encodeFixture) biome(x, y, z int) uint32 {
	if f.flatBiomes {
		return uint32(f.biomes[z<<4|x])
	}
	return uint32(f.biomes[(y-f.bottom)<<8|z<<4|x])
}

func encodeTestFixture(dimension string) encodeFixture {
	f := encodeFixture{
		registry:   &Registry{hashes: []uint32{7, 42, 301}, air: 7, water: 29},
		flatBiomes: dimension != "overworld",
	}
	switch dimension {
	case "overworld":
		f.bottom, f.top = overworld.MinY, overworld.MaxY
	case "nether":
		f.top = nether.Height
	case "end":
		f.top = end.Height
	}
	f.blocks = make([]uint16, 256*(f.top-f.bottom))
	if f.flatBiomes {
		f.biomes = make([]uint16, 256)
	} else {
		f.biomes = make([]uint16, len(f.blocks))
		f.water = make([]uint64, len(f.blocks)/64)
		f.waterlogged = func(x, y, z int) bool {
			// Sparse water in several sections, including both world bounds.
			return (x == 3 && z == 8 && y >= -10 && y < 24) ||
				(x == 15 && z == 0 && y == overworld.MinY) ||
				(x == 15 && z == 15 && y == overworld.MaxY-1)
		}
	}
	for i := range f.blocks {
		x, z, y := i&15, (i>>4)&15, f.bottom+(i>>8)
		if y < 63 {
			f.blocks[i] = uint16((x + y/7 + 2*z + 64) % 3)
		}
		if !f.flatBiomes {
			f.biomes[i] = uint16((x/4 + z/7 + (y+64)/7) % 9)
			if f.waterlogged(x, y, z) {
				f.water[i>>6] |= uint64(1) << (i & 63)
			}
		}
	}
	if f.flatBiomes {
		for i := range f.biomes {
			f.biomes[i] = uint16(((i&15)/4 + (i>>4)/7 + 64/7) % 9)
		}
	}
	return f
}

func (f encodeFixture) encode() []byte {
	return f.registry.encode(f.bottom, f.blocks, f.biomes, f.water)
}

func TestEncodeMatchesReference(t *testing.T) {
	for _, dimension := range []string{"overworld", "nether", "end"} {
		t.Run(dimension, func(t *testing.T) {
			f := encodeTestFixture(dimension)
			got := f.encode()
			want := referenceEncode(f.registry, f.bottom, f.top, f.block, f.biome, f.waterlogged)
			if !bytes.Equal(got, want) {
				t.Fatalf("encoded chunk differs from reference (got %d bytes, want %d)", len(got), len(want))
			}
		})
	}
}

func BenchmarkEncode(b *testing.B) {
	for _, dimension := range []string{"overworld", "nether", "end"} {
		b.Run(dimension, func(b *testing.B) {
			f := encodeTestFixture(dimension)
			b.ReportAllocs()
			b.ResetTimer()
			for i := 0; i < b.N; i++ {
				f.encode()
			}
		})
	}
}

type sample func(x, y, z int) uint32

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
