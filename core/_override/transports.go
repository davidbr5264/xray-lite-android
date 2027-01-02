// Replaces Xray's core/transports.go at build time: RAW (TCP) is the only transport
// REALITY with Vision needs here.
package core

import (
	"github.com/xtls/xray-core/transport/internet"
	"github.com/xtls/xray-core/transport/internet/raw"
)

// Transports provides the built-in transport table shared with internet.Transports.
var Transports = map[string]internet.Transport{
	"raw": {NewConfig: func() interface{} { return new(raw.Config) }, NewDialer: internet.DialerFromFunc(raw.Dial), Listen: raw.ListenTCP},
}

func init() {
	internet.Transports = Transports
}
