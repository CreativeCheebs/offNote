// Package embed talks to any OpenAI-compatible embeddings endpoint
// (Ollama, llama.cpp server, vLLM). The endpoint is configured in Settings
// and empty by default: semantic search simply stays off until one exists.
package embed

import (
	"bytes"
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"time"
)

var client = &http.Client{Timeout: 60 * time.Second}

// Fetch returns one embedding per input, in order.
func Fetch(baseURL, model string, inputs []string) ([][]float32, error) {
	baseURL = strings.TrimRight(strings.TrimSpace(baseURL), "/")
	if baseURL == "" || model == "" {
		return nil, fmt.Errorf("embeddings are not configured")
	}
	body, _ := json.Marshal(map[string]interface{}{"model": model, "input": inputs})
	req, err := http.NewRequest("POST", baseURL+"/embeddings", bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	req.Header.Set("Content-Type", "application/json")
	resp, err := client.Do(req)
	if err != nil {
		return nil, fmt.Errorf("could not reach the embeddings service")
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode > 299 {
		return nil, fmt.Errorf("the embeddings service returned HTTP %d", resp.StatusCode)
	}
	var out struct {
		Data []struct {
			Embedding []float32 `json:"embedding"`
			Index     int       `json:"index"`
		} `json:"data"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&out); err != nil {
		return nil, fmt.Errorf("the embeddings service returned an unreadable reply")
	}
	if len(out.Data) != len(inputs) {
		return nil, fmt.Errorf("the embeddings service returned %d vectors for %d notes", len(out.Data), len(inputs))
	}
	vecs := make([][]float32, len(inputs))
	for _, d := range out.Data {
		if d.Index < 0 || d.Index >= len(inputs) || len(d.Embedding) == 0 {
			return nil, fmt.Errorf("the embeddings service returned an unreadable reply")
		}
		vecs[d.Index] = d.Embedding
	}
	return vecs, nil
}
