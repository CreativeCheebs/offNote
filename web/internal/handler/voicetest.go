package handler

import (
	"bytes"
	"context"
	"database/sql"
	"encoding/binary"
	"html"
	"io"
	"mime/multipart"
	"net/http"
	"strconv"
	"strings"
	"time"

	"offnote-web/internal/auth"
	"offnote-web/internal/notes"
)

const voiceTestTimeout = 20 * time.Second

// voiceTestTransport lets tests trust a local TLS server; nil uses the default.
var voiceTestTransport http.RoundTripper

// silentWAV is about one second of 16 kHz mono 16-bit silence.
func silentWAV() []byte {
	const rate, samples = 16000, 16000
	dataLen := samples * 2
	var b bytes.Buffer
	b.WriteString("RIFF")
	binary.Write(&b, binary.LittleEndian, uint32(36+dataLen))
	b.WriteString("WAVEfmt ")
	binary.Write(&b, binary.LittleEndian, uint32(16))
	binary.Write(&b, binary.LittleEndian, uint16(1))
	binary.Write(&b, binary.LittleEndian, uint16(1))
	binary.Write(&b, binary.LittleEndian, uint32(rate))
	binary.Write(&b, binary.LittleEndian, uint32(rate*2))
	binary.Write(&b, binary.LittleEndian, uint16(2))
	binary.Write(&b, binary.LittleEndian, uint16(16))
	b.WriteString("data")
	binary.Write(&b, binary.LittleEndian, uint32(dataLen))
	b.Write(make([]byte, dataLen))
	return b.Bytes()
}

// voiceTestMessage maps an HTTP status (and a response that mentions the
// model) to a plain-language result. It never echoes the response body.
func voiceTestMessage(status int, mentionsModel bool) string {
	switch {
	case status >= 200 && status < 300:
		return "Works. Voice notes will be written down."
	case status == 401 || status == 403:
		return "The key was not accepted."
	case status == 404 || mentionsModel:
		return "The model name was not found."
	}
	return "The service said: HTTP " + strconv.Itoa(status) + "."
}

func (s *Server) settingsTranscriptionTest(w http.ResponseWriter, r *http.Request, u auth.User, udb *sql.DB) {
	setNoStore(w)
	if !sameOriginRequest(r) {
		http.Error(w, "Please test from the Settings page.", http.StatusForbidden)
		return
	}
	reply := func(msg string) {
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		io.WriteString(w, html.EscapeString(msg))
	}
	if !accountGate.allow("voicetest:" + strconv.FormatInt(u.ID, 10)) {
		reply("Too many tests. Wait a minute and try again.")
		return
	}
	if err := r.ParseForm(); err != nil {
		reply("Could not read the form.")
		return
	}
	baseURL := strings.TrimSpace(r.FormValue("base_url"))
	model := strings.TrimSpace(r.FormValue("model"))
	if baseURL == "" {
		reply("Enter the service address first.")
		return
	}
	if err := checkTranscriptionURL(baseURL); err != nil {
		reply(err.Error())
		return
	}
	if model == "" {
		model = "whisper-1"
	}
	key := strings.TrimSpace(r.FormValue("api_key"))
	if key == "" {
		// Same rule as saving: a saved key is only used for the address it was saved for.
		if cur, err := notes.GetAccountConfig(udb); err == nil {
			if saved := notes.SummarizeAccount(cur.YAML).Transcription; urlHost(saved.BaseURL) == urlHost(baseURL) {
				key = notes.SavedTranscriptionKey(cur.YAML)
			}
		}
	}

	var body bytes.Buffer
	mw := multipart.NewWriter(&body)
	mw.WriteField("model", model)
	fw, _ := mw.CreateFormFile("file", "test.wav")
	fw.Write(silentWAV())
	mw.Close()

	ctx, cancel := context.WithTimeout(r.Context(), voiceTestTimeout)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, "POST", strings.TrimRight(baseURL, "/")+"/audio/transcriptions", &body)
	if err != nil {
		reply("Could not reach that address.")
		return
	}
	req.Header.Set("Content-Type", mw.FormDataContentType())
	if key != "" {
		req.Header.Set("Authorization", "Bearer "+key)
	}
	client := &http.Client{
		Timeout:   voiceTestTimeout,
		Transport: voiceTestTransport,
		// Do not follow redirects: the key must not go to another address.
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}
	resp, err := client.Do(req)
	if err != nil {
		reply("Could not reach that address.")
		return
	}
	defer resp.Body.Close()
	snippet, _ := io.ReadAll(io.LimitReader(resp.Body, 4096))
	mentionsModel := resp.StatusCode >= 400 && strings.Contains(strings.ToLower(string(snippet)), "model")
	reply(voiceTestMessage(resp.StatusCode, mentionsModel))
}
