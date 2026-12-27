package worldgen

import (
	"encoding/binary"
	"math/bits"
)

// Helix's dimensions start and end on section boundaries. Blocks and 3D biomes
// use YZX order, as does the optional water bitset. Flat biomes use ZX order.
// EWG1 stores all palettes in XZY order across PocketMine's -64..319 range.
func (r *Registry) encode(bottom int, blocks, biomeIDs []uint16, waterBits []uint64) []byte {
	out := append(make([]byte, 0, 32768), "EWG1"...)
	var terrain, biomes, water [4096]uint32
	flatBiomes := len(biomeIDs) == 256
	top := bottom + len(blocks)/256
	// A column biome palette has at most 256 entries and 8 bits per index.
	var biomeStorage [3 + 4*256 + 4096]byte
	var biomePalette []byte
	if flatBiomes {
		for i := 0; i < len(biomes); i += 16 {
			v := uint32(biomeIDs[i&240|i>>8])
			for j := i; j < i+16; j++ {
				biomes[j] = v
			}
		}
		biomePalette = appendPalette(biomeStorage[:0], &biomes)
	}
	for base := -64; base < 320; base += 16 {
		if base < bottom || base >= top {
			out = appendUniformPalette(append(out, 1), r.air)
			out = append(out, biomePalette...)
			continue
		}
		offset := (base - bottom) * 256
		blockSection := blocks[offset:][:4096]
		for i := range terrain {
			terrain[i] = r.hashes[blockSection[transpose(i)]]
		}
		if !flatBiomes {
			biomeSection := biomeIDs[offset:][:4096]
			for i := range biomes {
				biomes[i] = uint32(biomeSection[transpose(i)])
			}
		}
		hasWater := false
		if waterBits != nil {
			waterSection := waterBits[offset/64:][:64]
			for i, word := range waterSection {
				if word != 0 && !hasWater {
					for j := range water {
						water[j] = r.air
					}
					hasWater = true
				}
				for word != 0 {
					water[transpose(i*64+bits.TrailingZeros64(word))] = r.water
					word &= word - 1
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
		if flatBiomes {
			out = append(out, biomePalette...)
		} else {
			out = appendPalette(out, &biomes)
		}
	}
	return out
}

// Swap the outer axes of a 16 by 16 by 16 section index.
func transpose(i int) int {
	return (i&15)<<8 | i&240 | i>>8
}

func appendUniformPalette(out []byte, value uint32) []byte {
	return binary.LittleEndian.AppendUint32(append(out, 0, 1, 0), value)
}

// Palette indices never straddle words. The trailing bits of each word are padding.
func appendPalette(out []byte, values *[4096]uint32) []byte {
	last := values[0]
	firstChange := 1
	for firstChange < len(values) && values[firstChange] == last {
		firstChange++
	}
	if firstChange == len(values) {
		return appendUniformPalette(out, last)
	}

	le := binary.LittleEndian
	start := len(out)
	out = append(out, 0, 0, 0)
	indices := make(map[uint32]uint16)
	var packed [4096]uint16
	out = le.AppendUint32(out, last)
	indices[last] = 0
	var id uint16
	for i := firstChange; i < len(values); i++ {
		v := values[i]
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
