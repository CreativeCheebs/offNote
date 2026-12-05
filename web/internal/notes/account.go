package notes

import (
	"bytes"
	"database/sql"
	"errors"
	"fmt"
	"io"
	"net/url"
	"strings"
	"time"

	"gopkg.in/yaml.v3"
)

// AccountConfig is the account-wide settings document shared by web,
// desktop and phones: the config sections connections, routing and
// transcription as YAML. Revision 0 with empty YAML means "not set yet".
type AccountConfig struct {
	Revision  int64  `json:"revision"`
	UpdatedAt string `json:"updated_at"`
	YAML      string `json:"yaml"`
	// SecretsHidden is set when tokens and API keys were removed for a
	// browser reader (see RedactAccountYAML).
	SecretsHidden bool `json:"secrets_hidden,omitempty"`
}

// AccountSections are the only top-level keys the account document may hold.
var AccountSections = []string{"connections", "routing", "transcription"}

// MaxAccountConfigBody caps a PUT /api/account/config request body.
const MaxAccountConfigBody = 256 << 10

// ErrRevisionConflict means another device saved first.
var ErrRevisionConflict = errors.New("revision conflict")

// GetAccountConfig returns the stored document, or revision 0 when none.
func GetAccountConfig(sqldb *sql.DB) (AccountConfig, error) {
	var c AccountConfig
	err := sqldb.QueryRow(`SELECT revision, updated_at, yaml FROM account_config WHERE id = 1`).Scan(&c.Revision, &c.UpdatedAt, &c.YAML)
	if errors.Is(err, sql.ErrNoRows) {
		return AccountConfig{}, nil
	}
	return c, err
}

// PutAccountConfig stores doc when base equals the current revision and
// returns the new revision. The check and write are one SQL statement, so
// two devices saving at once cannot both win. On a stale base it returns
// ErrRevisionConflict; the caller reads the current document to answer.
func PutAccountConfig(sqldb *sql.DB, base int64, doc string) (AccountConfig, error) {
	stamp := time.Now().UTC().Format(time.RFC3339)
	var res sql.Result
	var err error
	if base == 0 {
		res, err = sqldb.Exec(`INSERT OR IGNORE INTO account_config (id, revision, updated_at, yaml) VALUES (1, 1, ?, ?)`, stamp, doc)
	} else {
		res, err = sqldb.Exec(`UPDATE account_config SET revision = revision + 1, updated_at = ?, yaml = ? WHERE id = 1 AND revision = ?`, stamp, doc, base)
	}
	if err != nil {
		return AccountConfig{}, err
	}
	n, err := res.RowsAffected()
	if err != nil {
		return AccountConfig{}, err
	}
	if n != 1 {
		return AccountConfig{}, ErrRevisionConflict
	}
	return AccountConfig{Revision: base + 1, UpdatedAt: stamp, YAML: doc}, nil
}

// ValidateAccountYAML checks that doc is one YAML mapping (or empty) whose
// top-level keys are a subset of AccountSections, with the shapes both
// clients read: connections a list of mappings, routing and transcription
// mappings, and transcription.base_url (when set) an https address without
// a username or password. Anchors and aliases, nesting deeper than
// MaxAccountYAMLDepth and more than MaxAccountYAMLNodes nodes are refused,
// so a small document cannot become a huge one on a client. Error text
// names only the allowed section names, never document content.
func ValidateAccountYAML(doc string) error {
	root, err := parseAccountYAML(doc)
	if err != nil || root == nil {
		return err
	}
	seen := map[string]bool{}
	for i := 0; i+1 < len(root.Content); i += 2 {
		k, v := root.Content[i], root.Content[i+1]
		if k.Kind != yaml.ScalarNode || (k.Tag != "!!str" && k.Tag != "") {
			return errors.New("settings keys must be plain names")
		}
		switch k.Value {
		case "connections", "routing", "transcription":
		default:
			return errors.New("only connections, routing and transcription can be shared")
		}
		if seen[k.Value] {
			return fmt.Errorf("the %s section appears twice", k.Value)
		}
		seen[k.Value] = true
		switch k.Value {
		case "connections":
			if !isNull(v) {
				if v.Kind != yaml.SequenceNode {
					return errors.New("connections must be a list")
				}
				for _, item := range v.Content {
					if item.Kind != yaml.MappingNode {
						return errors.New("each connection must be a mapping")
					}
				}
			}
		case "routing", "transcription":
			if !isNull(v) && v.Kind != yaml.MappingNode {
				return fmt.Errorf("%s must be a mapping", k.Value)
			}
			if k.Value == "transcription" {
				if raw := scalarAt(v, "base_url"); raw != "" {
					if u, err := url.Parse(raw); err != nil || u.Scheme != "https" || u.Host == "" || u.User != nil {
						return errors.New("transcription base_url must be an https address without a username or password")
					}
				}
			}
		}
	}
	return nil
}

// parseAccountYAML returns the top-level mapping node, or nil for an empty
// document.
func parseAccountYAML(doc string) (*yaml.Node, error) {
	if strings.TrimSpace(doc) == "" {
		return nil, nil
	}
	dec := yaml.NewDecoder(strings.NewReader(doc))
	var d yaml.Node
	if err := dec.Decode(&d); err != nil {
		if errors.Is(err, io.EOF) {
			return nil, nil
		}
		// yaml.v3 messages can quote document text; keep them out.
		return nil, errors.New("settings are not valid YAML")
	}
	var extra yaml.Node
	if err := dec.Decode(&extra); !errors.Is(err, io.EOF) {
		return nil, errors.New("settings must be a single YAML document")
	}
	if nodes, depth := measure(&d, 0); depth > MaxAccountYAMLDepth || nodes > MaxAccountYAMLNodes {
		return nil, errors.New("settings are nested too deeply or are too large")
	}
	if hasAlias(&d) {
		return nil, errors.New("YAML anchors and aliases are not allowed in settings")
	}
	if d.Kind != yaml.DocumentNode || len(d.Content) != 1 {
		return nil, errors.New("settings must be a YAML mapping")
	}
	root := d.Content[0]
	if isNull(root) {
		return nil, nil
	}
	if root.Kind != yaml.MappingNode {
		return nil, errors.New("settings must be a YAML mapping")
	}
	return root, nil
}

func isNull(n *yaml.Node) bool {
	return n.Kind == yaml.ScalarNode && n.Tag == "!!null"
}

func hasAlias(n *yaml.Node) bool {
	if n.Kind == yaml.AliasNode || n.Anchor != "" {
		return true
	}
	for _, c := range n.Content {
		if hasAlias(c) {
			return true
		}
	}
	return false
}

// ConnectionSummary is the non-secret view of one destination: never the
// token, never the URL.
type ConnectionSummary struct {
	Name string
	Type string
}

// TagRule is one "#tag goes to connection" routing line.
type TagRule struct {
	Tag  string
	Dest string
}

// TranscriptionSummary is the voice-to-text section; the key is reported
// only as saved or not.
type TranscriptionSummary struct {
	BaseURL  string
	Model    string
	KeySaved bool
}

// AccountSummary is what web Settings shows of the shared document.
type AccountSummary struct {
	Connections   []ConnectionSummary
	Rules         []TagRule
	Default       string
	Transcription TranscriptionSummary
}

// SummarizeAccount reads a stored document for display. A document that
// fails to parse gives an empty summary; it was validated when stored.
func SummarizeAccount(doc string) AccountSummary {
	var out AccountSummary
	root, err := parseAccountYAML(doc)
	if err != nil || root == nil {
		return out
	}
	for i := 0; i+1 < len(root.Content); i += 2 {
		k, v := root.Content[i].Value, root.Content[i+1]
		switch k {
		case "connections":
			for _, item := range v.Content {
				if item.Kind == yaml.MappingNode {
					out.Connections = append(out.Connections, ConnectionSummary{
						Name: scalarAt(item, "name"), Type: scalarAt(item, "type"),
					})
				}
			}
		case "routing":
			out.Default = scalarAt(v, "default")
			if tags := valueAt(v, "tags"); tags != nil && tags.Kind == yaml.MappingNode {
				for j := 0; j+1 < len(tags.Content); j += 2 {
					out.Rules = append(out.Rules, TagRule{Tag: tags.Content[j].Value, Dest: tags.Content[j+1].Value})
				}
			}
		case "transcription":
			out.Transcription = TranscriptionSummary{
				BaseURL:  scalarAt(v, "base_url"),
				Model:    scalarAt(v, "model"),
				KeySaved: scalarAt(v, "api_key") != "",
			}
		}
	}
	return out
}

// SavedTranscriptionKey returns the stored voice-to-text API key, or "" when
// none. It is for server-side use only and must never reach a page or a log.
func SavedTranscriptionKey(doc string) string {
	root, err := parseAccountYAML(doc)
	if err != nil || root == nil {
		return ""
	}
	return scalarAt(valueAt(root, "transcription"), "api_key")
}

func valueAt(m *yaml.Node, key string) *yaml.Node {
	if m == nil || m.Kind != yaml.MappingNode {
		return nil
	}
	for i := 0; i+1 < len(m.Content); i += 2 {
		if m.Content[i].Value == key {
			return m.Content[i+1]
		}
	}
	return nil
}

func scalarAt(m *yaml.Node, key string) string {
	v := valueAt(m, key)
	if v == nil || v.Kind != yaml.ScalarNode || isNull(v) {
		return ""
	}
	return v.Value
}

// TranscriptionUpdate changes the voice-to-text section. Empty BaseURL or
// Model removes that key. APIKey nil keeps the saved key; a pointer to ""
// clears it; anything else replaces it.
type TranscriptionUpdate struct {
	BaseURL string
	Model   string
	APIKey  *string
}

// ApplyTranscription returns doc with the transcription section's
// base_url, model and api_key updated and every other key kept.
func ApplyTranscription(doc string, up TranscriptionUpdate) (string, error) {
	root, err := parseAccountYAML(doc)
	if err != nil {
		return "", err
	}
	if root == nil {
		root = &yaml.Node{Kind: yaml.MappingNode, Tag: "!!map"}
	}
	section := valueAt(root, "transcription")
	if section == nil || section.Kind != yaml.MappingNode {
		fresh := &yaml.Node{Kind: yaml.MappingNode, Tag: "!!map"}
		if section != nil {
			*section = *fresh
		} else {
			root.Content = append(root.Content,
				&yaml.Node{Kind: yaml.ScalarNode, Tag: "!!str", Value: "transcription"}, fresh)
		}
		section = valueAt(root, "transcription")
	}
	setOrDelete(section, "base_url", up.BaseURL)
	setOrDelete(section, "model", up.Model)
	if up.APIKey != nil {
		setOrDelete(section, "api_key", *up.APIKey)
	}
	var buf bytes.Buffer
	enc := yaml.NewEncoder(&buf)
	enc.SetIndent(2)
	if err := enc.Encode(root); err != nil {
		return "", err
	}
	if err := enc.Close(); err != nil {
		return "", err
	}
	return buf.String(), nil
}

func setOrDelete(m *yaml.Node, key, value string) {
	for i := 0; i+1 < len(m.Content); i += 2 {
		if m.Content[i].Value == key {
			if value == "" {
				m.Content = append(m.Content[:i], m.Content[i+2:]...)
				return
			}
			// Double-quoted, so "0123" or "yes" stays a string for every client.
			m.Content[i+1] = &yaml.Node{Kind: yaml.ScalarNode, Tag: "!!str", Value: value, Style: yaml.DoubleQuotedStyle}
			return
		}
	}
	if value != "" {
		m.Content = append(m.Content,
			&yaml.Node{Kind: yaml.ScalarNode, Tag: "!!str", Value: key},
			&yaml.Node{Kind: yaml.ScalarNode, Tag: "!!str", Value: value, Style: yaml.DoubleQuotedStyle})
	}
}

// Limits on a stored settings document (the document node is depth 0).
const (
	MaxAccountYAMLDepth = 16
	MaxAccountYAMLNodes = 20000
)

// measure returns the node count and deepest level under n.
func measure(n *yaml.Node, level int) (count, depth int) {
	count, depth = 1, level
	for _, c := range n.Content {
		cn, cd := measure(c, level+1)
		count += cn
		if cd > depth {
			depth = cd
		}
		if count > MaxAccountYAMLNodes || depth > MaxAccountYAMLDepth {
			return count, depth
		}
	}
	return count, depth
}

// isSecretKey matches keys that hold credentials: api_key and anything
// named like a token (sidecar_token, token, ...).
func isSecretKey(k string) bool {
	k = strings.ToLower(k)
	return k == "api_key" || strings.Contains(k, "token")
}

// RedactAccountYAML returns doc without any mapping entry whose key is a
// secret (see isSecretKey), at any depth. Browser sessions read this copy;
// device tokens read the full document.
func RedactAccountYAML(doc string) (string, error) {
	root, err := parseAccountYAML(doc)
	if err != nil || root == nil {
		return doc, err
	}
	redact(root)
	var buf bytes.Buffer
	enc := yaml.NewEncoder(&buf)
	enc.SetIndent(2)
	if err := enc.Encode(root); err != nil {
		return "", err
	}
	if err := enc.Close(); err != nil {
		return "", err
	}
	return buf.String(), nil
}

func redact(n *yaml.Node) {
	if n.Kind == yaml.MappingNode {
		kept := n.Content[:0]
		for i := 0; i+1 < len(n.Content); i += 2 {
			if n.Content[i].Kind == yaml.ScalarNode && isSecretKey(n.Content[i].Value) {
				continue
			}
			kept = append(kept, n.Content[i], n.Content[i+1])
		}
		n.Content = kept
	}
	for _, c := range n.Content {
		redact(c)
	}
}
