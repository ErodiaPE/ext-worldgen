// Package worldgen adapts Helix's Bedrock generation to PocketMine's subchunk layout.
package worldgen

import (
	"fmt"
	"io/fs"
	"os"

	"github.com/helix-bedrock/worldgen/biome"
	"github.com/helix-bedrock/worldgen/blocks"
	"github.com/helix-bedrock/worldgen/end"
	"github.com/helix-bedrock/worldgen/nether"
	"github.com/helix-bedrock/worldgen/overworld"
)

// Registry is shared across seeds and dimensions. No PocketMine runtime IDs are persisted.
type Registry struct {
	blocks     *blocks.Registry
	biomes     map[string]uint32
	hashes     []uint32
	air, water uint32
}

// Load reads the Endstone-format tables for the pinned generator version.
func Load(dir string) (*Registry, error) {
	return LoadFS(os.DirFS(dir))
}

// LoadFS also accepts the tables embedded in the PHP extension.
func LoadFS(tables fs.FS) (*Registry, error) {
	open := tables.Open
	p, err := open("block_palette.nbt")
	if err != nil {
		return nil, err
	}
	defer p.Close()
	t, err := open("block_types.json")
	if err != nil {
		return nil, err
	}
	defer t.Close()
	reg, err := blocks.Load(p, t)
	if err != nil {
		return nil, err
	}
	l, err := open("block_light.json")
	if err != nil {
		return nil, err
	}
	defer l.Close()
	if err := reg.LoadLight(l); err != nil {
		return nil, err
	}
	tr, err := open("block_translucency.json")
	if err != nil {
		return nil, err
	}
	defer tr.Close()
	if err := reg.LoadTranslucency(tr); err != nil {
		return nil, err
	}
	b, err := open("biomes.json")
	if err != nil {
		return nil, err
	}
	defer b.Close()
	ids, err := biome.LoadIDs(b)
	if err != nil {
		return nil, err
	}
	r := &Registry{blocks: reg, biomes: ids, hashes: make([]uint32, reg.Len())}
	for i := range r.hashes {
		state, _ := reg.State(uint32(i))
		r.hashes[i] = blocks.Hash(state)
	}
	air, okAir := reg.Default("minecraft:air")
	water, okWater := reg.Default("minecraft:water")
	if !okAir || !okWater {
		return nil, fmt.Errorf("missing air or water in block table")
	}
	r.air, r.water = r.hashes[air], r.hashes[water]
	return r, nil
}

// World identifies one independent terrain cache.
type World struct {
	Dimension  string
	Seed       int64
	Structures bool
}

// Generate returns one complete EWG1 chunk. Calls may run concurrently.
type Generate func(x, z int32) []byte

// New creates a generator with terrain and decoration both enabled.
func (r *Registry) New(w World) (Generate, error) {
	switch w.Dimension {
	case "nether":
		cfg := nether.Vanilla()
		cfg.Skip.Structures = !w.Structures
		if !w.Structures {
			cfg.Features.Disable("*fossil*")
		}
		g, err := nether.New(w.Seed, r.blocks, r.biomes, nether.WithConfig(cfg))
		if err != nil {
			return nil, err
		}
		cache := nether.NewCache(g, 256)
		return func(x, z int32) []byte {
			var c nether.Chunk
			cache.Generate(x, z, &c)
			return r.encode(0, nether.Height, c.Block, func(x, _, z int) uint32 { return c.Biome(x, z) }, nil, true)
		}, nil
	case "end":
		cfg := end.Vanilla()
		cfg.Skip.Cities, cfg.Skip.Pillars, cfg.Skip.Gateways = !w.Structures, !w.Structures, !w.Structures
		g, err := end.New(w.Seed, r.blocks, r.biomes, end.WithConfig(cfg))
		if err != nil {
			return nil, err
		}
		cache := end.NewCache(g, 256)
		return func(x, z int32) []byte {
			var c end.Chunk
			cache.Generate(x, z, &c)
			return r.encode(0, end.Height, c.Block, func(x, _, z int) uint32 { return c.Biome(x, z) }, nil, true)
		}, nil
	case "overworld":
		cfg := overworld.Vanilla()
		cfg.Skip.Structures = !w.Structures
		g, err := overworld.NewOverworld(w.Seed, r.blocks, r.biomes, overworld.WithConfig(cfg))
		if err != nil {
			return nil, err
		}
		cache := overworld.NewTerrainCache(g, 256)
		return func(x, z int32) []byte {
			var c overworld.Chunk
			cache.Generate(x, z, &c)
			return r.encode(overworld.MinY, overworld.MaxY, c.Block, c.Biome, c.Waterlogged, false)
		}, nil
	default:
		return nil, fmt.Errorf("unknown dimension %q", w.Dimension)
	}
}
