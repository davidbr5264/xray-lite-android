package xcore

import (
	"encoding/json"
	"fmt"
	"strings"
	"testing"

	core "github.com/xtls/xray-core/core"
	"github.com/xtls/xray-core/infra/conf/serial"
	"google.golang.org/protobuf/proto"
	"google.golang.org/protobuf/reflect/protoreflect"

	common "github.com/xtls/xray-core/common/serial"
)

const (
	testID  = "11111111-2222-3333-4444-555555555555"
	testKey = "SbVKOEMjK0sIlbwg4akyBg5mL5KZwwB-ed4eEE7YnRc"
)

type object = map[string]any

// reference is the same setup written as ordinary Xray JSON.
func reference(bypass bool, password string) string {
	local := append([]string{}, localCIDRs...)
	rules := []object{{"type": "field", "outboundTag": "proxy", "inboundTag": []string{"dns-internal"}}}
	inbounds := []object{{
		"tag": "tun-in", "protocol": "tun", "settings": object{"name": "xray0", "MTU": 8000},
		"sniffing": object{"enabled": true, "destOverride": []string{"http", "tls", "quic"}, "ipsExcluded": local},
	}}
	if password != "" {
		inbounds = append(inbounds, object{
			"tag": "share-in", "listen": "0.0.0.0", "port": sharePort, "protocol": "socks",
			"settings": object{"auth": "password", "udp": true,
				"accounts": []object{{"user": shareUser, "pass": password}}},
		})
		in := []string{"share-in"}
		rules = append(rules,
			object{"type": "field", "outboundTag": "block", "inboundTag": in, "ip": local},
			object{"type": "field", "outboundTag": "proxy", "inboundTag": in, "source": privateCIDRs},
			object{"type": "field", "outboundTag": "block", "inboundTag": in})
	}
	outbounds := []object{
		{"tag": "proxy", "protocol": "vless",
			"settings": object{"address": "example.com", "port": 443, "id": testID,
				"flow": "xtls-rprx-vision", "encryption": "none"},
			"streamSettings": object{"network": "raw", "security": "reality", "realitySettings": object{
				"serverName": "example.org", "fingerprint": "chrome", "publicKey": testKey,
				"shortId": "ab12", "spiderX": "/a?p=1-2&x=y"}}},
		{"tag": "dns-out", "protocol": "dns"},
		{"tag": "block", "protocol": "blackhole"},
	}
	lan := "block"
	if bypass {
		lan = "direct"
		outbounds = append(outbounds, object{"tag": "direct", "protocol": "freedom"})
	}
	rules = append(rules,
		object{"type": "field", "outboundTag": "dns-out", "inboundTag": []string{"tun-in"}, "port": "53"},
		object{"type": "field", "outboundTag": "block", "port": "853"},
		object{"type": "field", "outboundTag": lan, "ip": local})
	text, _ := json.Marshal(object{
		"log": object{"loglevel": "warning", "access": "none"},
		"dns": object{"tag": "dns-internal", "serveStale": true, "serveExpiredTTL": 3600,
			"servers": []string{"https://1.1.1.1/dns-query", "https://8.8.8.8/dns-query"}},
		"inbounds": inbounds, "outbounds": outbounds,
		"routing": object{"domainStrategy": "AsIs", "rules": rules},
	})
	return string(text)
}

// flatten prints a config with every nested TypedMessage decoded, apps keyed by type,
// so that ordering and protobuf encoding differences do not matter.
func flatten(t *testing.T, config *core.Config) map[string]string {
	var expand func(m proto.Message) any
	expand = func(m proto.Message) any {
		if typed, ok := m.(*common.TypedMessage); ok {
			inner, err := typed.GetInstance()
			if err != nil {
				t.Fatal(err)
			}
			return object{"type": typed.Type, "value": expand(inner)}
		}
		out := object{}
		m.ProtoReflect().Range(func(f protoreflect.FieldDescriptor, v protoreflect.Value) bool {
			name := string(f.Name())
			switch {
			case f.IsList() && f.Message() != nil:
				var list []any
				for i := range v.List().Len() {
					list = append(list, expand(v.List().Get(i).Message().Interface()))
				}
				out[name] = list
			case f.Message() != nil && !f.IsMap():
				out[name] = expand(v.Message().Interface())
			case f.IsMap():
				entries := map[string]string{}
				v.Map().Range(func(k protoreflect.MapKey, value protoreflect.Value) bool {
					entries[k.String()] = fmt.Sprint(value.Interface())
					return true
				})
				out[name] = entries
			case f.IsList():
				var list []string
				for i := range v.List().Len() {
					list = append(list, fmt.Sprint(v.List().Get(i).Interface()))
				}
				out[name] = list
			default:
				out[name] = fmt.Sprint(v.Interface())
			}
			return true
		})
		return out
	}
	text := func(v any) string { b, _ := json.MarshalIndent(v, "", " "); return string(b) }
	result := map[string]string{}
	for _, app := range config.App {
		result["app "+app.Type] = text(expand(app))
	}
	for _, in := range config.Inbound {
		result["inbound "+in.Tag] = text(expand(in))
	}
	for _, out := range config.Outbound {
		result["outbound "+out.Tag] = text(expand(out))
	}
	return result
}

func TestMatchesXrayLoader(t *testing.T) {
	for _, bypass := range []bool{false, true} {
		for _, password := range []string{"", "abcdefgh2345"} {
			input, _ := json.Marshal(params{
				Address: "example.com", Port: 443, ID: testID, Flow: "xtls-rprx-vision",
				ServerName: "example.org", PublicKey: testKey, ShortID: "ab12", SpiderX: "/a?p=1-2&x=y",
				MTU: 8000, BypassLAN: bypass, SharePassword: password,
			})
			got, err := buildConfig(string(input))
			if err != nil {
				t.Fatal(err)
			}
			want, err := serial.LoadJSONConfig(strings.NewReader(reference(bypass, password)))
			if err != nil {
				t.Fatal(err)
			}
			a, b := flatten(t, got), flatten(t, want)
			for key := range b {
				if a[key] != b[key] {
					t.Errorf("bypass=%v share=%v: %s differs\ngot: %s\nwant: %s", bypass, password != "", key, a[key], b[key])
				}
			}
			for key := range a {
				if _, ok := b[key]; !ok {
					t.Errorf("unexpected %s", key)
				}
			}
		}
	}
}

func TestRejects(t *testing.T) {
	for _, bad := range []string{
		`{"flow":""}`,
		`{"address":"a","port":1,"id":"` + testID + `","flow":"xtls-rprx-vision","publicKey":"x"}`,
		`{"address":"a","port":1,"id":"` + testID + `","flow":"xtls-rprx-vision","publicKey":"` + testKey + `","fingerprint":"unsafe"}`,
	} {
		if _, err := buildConfig(bad); err == nil {
			t.Error("accepted", bad)
		}
	}
}

// Starts the core (without the TUN device), which fails if the trimmed build lacks a part.
func TestStarts(t *testing.T) {
	input, _ := json.Marshal(params{
		Address: "127.0.0.1", Port: 1, ID: testID, Flow: "xtls-rprx-vision",
		ServerName: "example.org", PublicKey: testKey, MTU: 8000, BypassLAN: true, SharePassword: "abcdefgh2345",
	})
	config, err := buildConfig(string(input))
	if err != nil {
		t.Fatal(err)
	}
	if _, ok := core.ProxyInbounds[config.Inbound[0].ProxySettings.Type]; !ok {
		t.Fatal("TUN inbound is not built in")
	}
	config.Inbound = config.Inbound[1:]
	server, err := core.New(config)
	if err != nil {
		t.Fatal(err)
	}
	defer server.Close()
	if err := server.Start(); err != nil {
		t.Fatal(err)
	}
}
