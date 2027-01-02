// Package xcore is the Xray core cut down to what XrayLite uses:
// VLESS + REALITY + Vision in from a TUN device, plus the LAN share proxy.
package xcore

import (
	"os"
	"strconv"
	"sync"

	core "github.com/xtls/xray-core/core"
)

var (
	mutex    sync.Mutex
	instance *core.Instance
)

// Start runs the core on the given TUN file descriptor, replacing a running one.
func Start(paramsJSON string, tunFd int32) error {
	config, err := buildConfig(paramsJSON)
	if err != nil {
		return err
	}
	mutex.Lock()
	defer mutex.Unlock()
	if err := stop(); err != nil {
		return err
	}
	// The TUN inbound reads its descriptor from here.
	if err := os.Setenv("xray.tun.fd", strconv.Itoa(int(tunFd))); err != nil {
		return err
	}
	server, err := core.New(config)
	if err != nil {
		return err
	}
	if err := server.Start(); err != nil {
		server.Close()
		return err
	}
	instance = server
	return nil
}

// Stop shuts the core down. It does nothing when the core is not running.
func Stop() error {
	mutex.Lock()
	defer mutex.Unlock()
	return stop()
}

func stop() error {
	if instance == nil {
		return nil
	}
	err := instance.Close()
	instance = nil
	return err
}
