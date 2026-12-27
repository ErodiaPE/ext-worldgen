package worldgen

import (
	"encoding/binary"
	"math/bits"
)

type sample func(x, y, z int) uint32

// The two shorter dimensions still need biome palettes throughout PM's -64..319 range.
func (r *Registry) encode(bottom, top int, block, biome sample, waterlogged func(int, int, int) bool) []byte {
	out := append(make([]byte, 0, 32768), "EWG1"...)
	var terrain, biomes, water [4096]uint32
	for base := -64; base < 320; base += 16 {
		hasWater := false
		for i := range terrain {
			x, y, z := i>>8, base+(i&15), (i>>4)&15
			biomes[i] = biome(x, y, z)
			terrain[i] = r.air
			if y >= bottom && y < top {
				terrain[i] = r.hashes[block(x, y, z)]
			}
			if waterlogged != nil {
				water[i] = r.air
				if waterlogged(x, y, z) {
					water[i] = r.water
					hasWater = true
				}
			}
		}
		if hasWater {
			out = append(out, 2)
		} else {
			out = append(out, 1)
		}
		out = appendPalette(out, &terrain)
		if hasWater {
			out = appendPalette(out, &water)
		}
		out = appendPalette(out, &biomes)
	}
	return out
}

// Palette indices never straddle words. The trailing bits of each word are padding.
func appendPalette(out []byte, values *[4096]uint32) []byte {
	le := binary.LittleEndian
	start := len(out)
	out = append(out, 0, 0, 0)
	indices := make(map[uint32]uint16)
	var packed [4096]uint16
	last := values[0]
	out = le.AppendUint32(out, last)
	indices[last] = 0
	var id uint16
	for i, v := range values {
		if v != last {
			var ok bool
			if id, ok = indices[v]; !ok {
				id = uint16(len(indices))
				indices[v] = id
				out = le.AppendUint32(out, v)
			}
			last = v
		}
		packed[i] = id
	}
	n := len(indices)
	le.PutUint16(out[start+1:], uint16(n))
	if n == 1 {
		return out
	}
	width := bits.Len(uint(n - 1))
	if width > 8 {
		width = 16
	} else if width == 7 {
		width = 8
	}
	out[start] = byte(width)
	perWord := 32 / width
	for i := 0; i < len(packed); i += perWord {
		var word uint32
		for j := 0; j < perWord && i+j < len(packed); j++ {
			word |= uint32(packed[i+j]) << (j * width)
		}
		out = le.AppendUint32(out, word)
	}
	return out
}
