package xcore

// Builds Xray's configuration objects directly. Xray's JSON loader (infra/conf) refers to
// every protocol and transport, so using it would link all of them into the library.
// config_test.go checks the result against that loader; run it after every core update.

import (
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/url"
	"strconv"
	"strings"

	"github.com/xtls/xray-core/app/dispatcher"
	"github.com/xtls/xray-core/app/dns"
	applog "github.com/xtls/xray-core/app/log"
	"github.com/xtls/xray-core/app/proxyman"
	"github.com/xtls/xray-core/app/router"
	commlog "github.com/xtls/xray-core/common/log"
	"github.com/xtls/xray-core/common/geodata"
	"github.com/xtls/xray-core/common/net"
	"github.com/xtls/xray-core/common/protocol"
	"github.com/xtls/xray-core/common/serial"
	"github.com/xtls/xray-core/common/uuid"
	core "github.com/xtls/xray-core/core"
	dnsproxy "github.com/xtls/xray-core/proxy/dns"
	"github.com/xtls/xray-core/proxy/freedom"
	"github.com/xtls/xray-core/proxy/socks"
	"github.com/xtls/xray-core/proxy/tun"
	"github.com/xtls/xray-core/proxy/vless"
	"github.com/xtls/xray-core/proxy/vless/outbound"
	"github.com/xtls/xray-core/transport/internet"
	"github.com/xtls/xray-core/transport/internet/reality"
	"github.com/xtls/xray-core/transport/internet/tls"
)

// params is the JSON the app passes to Start.
type params struct {
	Address       string `json:"address"`
	Port          int    `json:"port"`
	ID            string `json:"id"`
	Flow          string `json:"flow"`
	ServerName    string `json:"serverName"`
	Fingerprint   string `json:"fingerprint"`
	PublicKey     string `json:"publicKey"`
	ShortID       string `json:"shortId"`
	SpiderX       string `json:"spiderX"`
	Mldsa65Verify string `json:"mldsa65Verify"`
	MTU           int    `json:"mtu"`
	BypassLAN     bool   `json:"bypassLan"`
	// SharePassword is empty while LAN sharing is off.
	SharePassword string `json:"sharePassword"`
}

var (
	privateCIDRs = []string{"10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16"}
	localCIDRs   = append([]string{"127.0.0.0/8", "::1/128", "fc00::/7", "fe80::/10"}, privateCIDRs...)
)

const (
	shareUser = "xraylite"
	sharePort = 10810
)

func realityConfig(p *params) (*reality.Config, error) {
	c := &reality.Config{
		Fingerprint: strings.ToLower(p.Fingerprint),
		ServerName:  p.ServerName,
		ShortId:     make([]byte, 8),
		SpiderY:     make([]int64, 10),
	}
	if c.Fingerprint == "" {
		c.Fingerprint = "chrome"
	}
	if c.Fingerprint == "unsafe" || c.Fingerprint == "hellogolang" || tls.GetFingerprint(c.Fingerprint) == nil {
		return nil, fmt.Errorf("unsupported fingerprint %q", p.Fingerprint)
	}
	var err error
	if c.PublicKey, err = base64.RawURLEncoding.DecodeString(p.PublicKey); err != nil || len(c.PublicKey) != 32 {
		return nil, errors.New("invalid REALITY public key")
	}
	if len(p.ShortID) > 16 {
		return nil, errors.New("REALITY short ID is too long")
	}
	if _, err = hex.Decode(c.ShortId, []byte(p.ShortID)); err != nil {
		return nil, errors.New("invalid REALITY short ID")
	}
	if p.Mldsa65Verify != "" {
		if c.Mldsa65Verify, err = base64.RawURLEncoding.DecodeString(p.Mldsa65Verify); err != nil || len(c.Mldsa65Verify) != 1952 {
			return nil, errors.New("invalid ML-DSA-65 key")
		}
	}

	spider := p.SpiderX
	if spider == "" {
		spider = "/"
	}
	u, err := url.Parse(spider)
	if err != nil || spider[0] != '/' {
		return nil, errors.New("invalid spiderX")
	}
	// Ranges such as "p=100-200" tune the crawler and are not part of the path.
	q := u.Query()
	for i, name := range []string{"p", "c", "t", "i", "r"} {
		if v := q.Get(name); v != "" {
			s := strings.Split(v, "-")
			c.SpiderY[2*i], _ = strconv.ParseInt(s[0], 10, 64)
			c.SpiderY[2*i+1] = c.SpiderY[2*i]
			if len(s) > 1 {
				c.SpiderY[2*i+1], _ = strconv.ParseInt(s[1], 10, 64)
			}
		}
		q.Del(name)
	}
	u.RawQuery = q.Encode()
	c.SpiderX = u.String()
	return c, nil
}

func proxyOutbound(p *params) (*core.OutboundHandlerConfig, error) {
	id, err := uuid.ParseString(p.ID)
	if err != nil {
		return nil, errors.New("invalid user ID")
	}
	if p.Flow != vless.XRV && p.Flow != vless.XRV+"-udp443" {
		return nil, errors.New("only the xtls-rprx-vision flow is supported")
	}
	if p.Address == "" || p.Port < 1 || p.Port > 65535 {
		return nil, errors.New("invalid server address or port")
	}
	security, err := realityConfig(p)
	if err != nil {
		return nil, err
	}
	settings := serial.ToTypedMessage(security)
	return &core.OutboundHandlerConfig{
		Tag: "proxy",
		SenderSettings: serial.ToTypedMessage(&proxyman.SenderConfig{
			StreamSettings: &internet.StreamConfig{
				ProtocolName:     "raw",
				SecurityType:     settings.Type,
				SecuritySettings: []*serial.TypedMessage{settings},
			},
		}),
		ProxySettings: serial.ToTypedMessage(&outbound.Config{
			Vnext: &protocol.ServerEndpoint{
				Address: net.NewIPOrDomain(net.ParseAddress(p.Address)),
				Port:    uint32(p.Port),
				User: &protocol.User{Account: serial.ToTypedMessage(&vless.Account{
					Id:         id.String(),
					Flow:       p.Flow,
					Encryption: "none",
				})},
			},
		}),
	}, nil
}

func buildConfig(text string) (*core.Config, error) {
	var p params
	if err := json.Unmarshal([]byte(text), &p); err != nil {
		return nil, err
	}
	proxy, err := proxyOutbound(&p)
	if err != nil {
		return nil, err
	}
	local, err := geodata.ParseIPRules(localCIDRs)
	if err != nil {
		return nil, err
	}
	private, err := geodata.ParseIPRules(privateCIDRs)
	if err != nil {
		return nil, err
	}

	plain := func(tag string, settings *serial.TypedMessage) *core.OutboundHandlerConfig {
		return &core.OutboundHandlerConfig{
			Tag:            tag,
			SenderSettings: serial.ToTypedMessage(&proxyman.SenderConfig{}),
			ProxySettings:  settings,
		}
	}
	outbounds := []*core.OutboundHandlerConfig{
		proxy,
		plain("dns-out", serial.ToTypedMessage(&dnsproxy.Config{RewriteServer: &net.Endpoint{}})),
		plain("block", serial.ToTypedMessage(&freedom.Config{Firewall: []*freedom.FirewallConfig{{
			Action:   freedom.RuleAction_Block,
			Delay:    &freedom.Range{},
			LogLevel: commlog.Severity_Unknown.Enum(),
		}}})),
	}

	inbounds := []*core.InboundHandlerConfig{{
		Tag: "tun-in",
		ReceiverSettings: serial.ToTypedMessage(&proxyman.ReceiverConfig{
			SniffingSettings: &proxyman.SniffingConfig{
				Enabled:             true,
				DestinationOverride: []string{"http", "tls", "quic"},
				// A sniffed domain must not replace a LAN address.
				IpsExcluded: local,
			},
		}),
		ProxySettings: serial.ToTypedMessage(&tun.Config{Name: "xray0", Desc: "Wintun", MTU: uint32(p.MTU)}),
	}}

	rule := func(tag string, r *router.RoutingRule) *router.RoutingRule {
		r.TargetTag = &router.RoutingRule_Tag{Tag: tag}
		return r
	}
	rules := []*router.RoutingRule{rule("proxy", &router.RoutingRule{InboundTag: []string{"dns-internal"}})}

	if p.SharePassword != "" {
		inbounds = append(inbounds, &core.InboundHandlerConfig{
			Tag: "share-in",
			ReceiverSettings: serial.ToTypedMessage(&proxyman.ReceiverConfig{
				// IPv4 only, so a public IPv6 address is never listening.
				Listen:   net.NewIPOrDomain(net.AnyIP),
				PortList: &net.PortList{Range: []*net.PortRange{net.SinglePortRange(sharePort)}},
			}),
			// Serves HTTP proxy requests on the same port.
			ProxySettings: serial.ToTypedMessage(&socks.ServerConfig{
				AuthType:   socks.AuthType_PASSWORD,
				Accounts:   map[string]string{shareUser: p.SharePassword},
				UdpEnabled: true,
			}),
		})
		// Shared connections only ever go to the proxy or nowhere, never "direct".
		shared := []string{"share-in"}
		rules = append(rules,
			rule("block", &router.RoutingRule{InboundTag: shared, Ip: local}),
			rule("proxy", &router.RoutingRule{InboundTag: shared, SourceIp: private}),
			rule("block", &router.RoutingRule{InboundTag: shared}),
		)
	}

	port := func(n net.Port) *net.PortList {
		return &net.PortList{Range: []*net.PortRange{net.SinglePortRange(n)}}
	}
	lanTarget := "block"
	if p.BypassLAN {
		lanTarget = "direct"
		outbounds = append(outbounds, plain("direct", serial.ToTypedMessage(&freedom.Config{})))
	}
	rules = append(rules,
		rule("dns-out", &router.RoutingRule{InboundTag: []string{"tun-in"}, PortList: port(53)}),
		// Android Private DNS probes (DoT), so that DNS stays on port 53.
		rule("block", &router.RoutingRule{PortList: port(853)}),
		rule(lanTarget, &router.RoutingRule{Ip: local}),
	)

	// DNS over HTTPS, sent through the proxy.
	var servers []*dns.NameServer
	for _, address := range []string{"https://1.1.1.1/dns-query", "https://8.8.8.8/dns-query"} {
		servers = append(servers, &dns.NameServer{
			Address:  &net.Endpoint{Network: net.Network_UDP, Address: net.NewIPOrDomain(net.ParseAddress(address))},
			PolicyID: 1,
		})
	}
	staleTTL := uint32(3600)

	return &core.Config{
		App: []*serial.TypedMessage{
			serial.ToTypedMessage(&applog.Config{
				ErrorLogType:  applog.LogType_Console,
				ErrorLogLevel: commlog.Severity_Warning,
				AccessLogType: applog.LogType_None,
			}),
			serial.ToTypedMessage(&dispatcher.Config{}),
			serial.ToTypedMessage(&proxyman.InboundConfig{}),
			serial.ToTypedMessage(&proxyman.OutboundConfig{}),
			serial.ToTypedMessage(&dns.Config{
				Tag:             "dns-internal",
				NameServer:      servers,
				ServeStale:      true,
				ServeExpiredTTL: staleTTL,
			}),
			serial.ToTypedMessage(&router.Config{Rule: rules}),
		},
		Inbound:  inbounds,
		Outbound: outbounds,
	}, nil
}
