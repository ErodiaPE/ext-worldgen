//go:build cgo && erodia

// Package main exports a narrow C ABI for static linking into php_worldgen.
package main

/*
#include <stdlib.h>
#include <stdint.h>
*/
import "C"

import (
	"embed"
	"fmt"
	"io/fs"
	"sync"
	"unsafe"

	"github.com/ErodiaPE/ext-worldgen"
)

//go:embed registry
var tables embed.FS

var registry = sync.OnceValues(func() (*worldgen.Registry, error) {
	dir, err := fs.Sub(tables, "registry")
	if err != nil {
		return nil, err
	}
	return worldgen.LoadFS(dir)
})

type entry struct {
	generate worldgen.Generate
	lastUsed uint64
}

var (
	mu       sync.Mutex
	sequence uint64
	worlds   = map[worldgen.World]entry{}
)

// The PHP workers share a bounded cache. Only creation and lookup need this lock.
func generator(w worldgen.World) (worldgen.Generate, error) {
	reg, err := registry()
	if err != nil {
		return nil, err
	}
	mu.Lock()
	defer mu.Unlock()
	e, ok := worlds[w]
	if !ok {
		e.generate, err = reg.New(w)
		if err != nil {
			return nil, err
		}
		if len(worlds) >= 8 {
			oldest := sequence
			var evict worldgen.World
			for key, value := range worlds {
				if value.lastUsed <= oldest {
					oldest, evict = value.lastUsed, key
				}
			}
			delete(worlds, evict)
		}
	}
	sequence++
	e.lastUsed = sequence
	worlds[w] = e
	return e.generate, nil
}

// A negative length indicates an error. Ownership of *output passes to PHP,
// which calls ewg_release after copying the bytes into a Zend string.
//
//export ewg_generate
func ewg_generate(dim *C.char, seed C.int64_t, structures C.int, x, z C.int32_t, output *unsafe.Pointer) (length C.int) {
	fail := func(err error) C.int {
		message := err.Error()
		*output = unsafe.Pointer(C.CString(message))
		return -C.int(len(message))
	}
	defer func() {
		if p := recover(); p != nil {
			length = fail(fmt.Errorf("Bedrock generation failed: %v", p))
		}
	}()
	w := worldgen.World{Dimension: C.GoString(dim), Seed: int64(seed), Structures: structures != 0}
	g, err := generator(w)
	if err != nil {
		return fail(err)
	}
	payload := g(int32(x), int32(z))
	if len(payload) == 0 {
		return fail(fmt.Errorf("empty chunk from %s", w.Dimension))
	}
	*output = C.CBytes(payload)
	return C.int(len(payload))
}

//export ewg_release
func ewg_release(p unsafe.Pointer) { C.free(p) }

func main() {}
