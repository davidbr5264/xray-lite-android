// Replaces Xray's core/config.go at build time. The original links the JSON, TOML and YAML
// loaders, which refer to every protocol. XrayLite passes a built Config to core.New.
package core

import "github.com/xtls/xray-core/common/errors"

// LoadConfig is what core.StartInstance calls; no text formats are built in.
func LoadConfig(formatName string, input interface{}) (*Config, error) {
	return nil, errors.New("config loading is not built in")
}
