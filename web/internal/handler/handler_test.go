package handler

import (
	"net/http/httptest"
	"strings"
	"testing"

	"offnote-web/internal/notes"
	"time"
)

func TestDayLabelAndClock(t *testing.T) {
	now := time.Date(2026, 12, 2, 15, 0, 0, 0, time.UTC)
	cases := []struct {
		name, in, label string
	}{
		{"today rfc3339", "2026-12-02T09:30:00Z", "Today"},
		{"today sqlite", "2026-12-02 00:05:00", "Today"},
		{"yesterday", "2026-12-01T23:59:00Z", "Yesterday"},
		{"older same year", "2026-03-04T10:00:00Z", "Wed 4 Mar"},
		{"other year", "2025-12-31T10:00:00Z", "Wed 31 Dec 2025"},
		{"naive T layout", "2026-12-02T08:00:00", "Today"},
		{"unparseable", "last tuesday", ""},
		{"empty", "", ""},
	}
	for _, c := range cases {
		if got := dayLabelAt(c.in, now); got != c.label {
			t.Errorf("%s: dayLabelAt(%q) = %q, want %q", c.name, c.in, got, c.label)
		}
	}

	oldLocal := time.Local
	time.Local = time.UTC
	defer func() { time.Local = oldLocal }()
	for in, want := range map[string]string{
		"2026-12-02T14:05:00Z": "14:05",
		"2026-12-02 07:09:10":  "07:09",
		"garbage":              "garbage",
	} {
		if got := clockOf(in); got != want {
			t.Errorf("clockOf(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestBackToWithout(t *testing.T) {
	cases := []struct {
		referer string
		keys    []string
		want    string
	}{
		{"", []string{"saved"}, "/"},
		{"http://example.com/?saved=1", []string{"saved", "archived"}, "/"},
		{"http://evil.test/?x=1", []string{"saved"}, "/"},
		{"//evil.test/x", []string{"saved"}, "/"},
		{"http://example.com/?tag=a&archived=7&q=x", []string{"archived"}, "/?q=x&tag=a"},
		{"/archive?archived=3", []string{"saved", "archived"}, "/archive"},
		{"/?tag=a", []string{"saved"}, "/?tag=a"},
	}
	for _, c := range cases {
		r := httptest.NewRequest("POST", "/notes/1/unarchive", nil)
		if c.referer != "" {
			r.Header.Set("Referer", c.referer)
		}
		if got := backToWithout(r, c.keys...); got != c.want {
			t.Errorf("backToWithout(%q, %v) = %q, want %q", c.referer, c.keys, got, c.want)
		}
	}
}

func TestIndexKeepsDraftOnError(t *testing.T) {
	s, err := New(nil, t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	w := httptest.NewRecorder()
	s.render(w, "index.html", pageData{Error: "empty note", Draft: "keep <me> #x", DraftLocation: "Home", Columns: 1})
	out := w.Body.String()
	for _, want := range []string{"empty note", "keep &lt;me&gt; #x</textarea>", `value="Home"`} {
		if !strings.Contains(out, want) {
			t.Errorf("page missing %q", want)
		}
	}
}

func TestTimelinePinAndFilterLinks(t *testing.T) {
	s, u, session := pairingTestServer(t)
	db, err := notes.Open(s.DataDir, u.ID)
	if err != nil {
		t.Fatal(err)
	}
	defer db.Close()
	id, err := notes.Ingest(db, "Before <trip> #weekend, #walk", "West Lake", nil, nil, "web")
	if err != nil {
		t.Fatal(err)
	}
	if err := notes.Pin(db, id); err != nil {
		t.Fatal(err)
	}
	page := func(route string) string {
		return doReq(s, "GET", route, "", sameOriginCookie(session)).Body.String()
	}
	all := page("/")
	if strings.Count(all, "Before &lt;trip&gt;") != 1 || !strings.Contains(all, `href="/?tag=weekend">#weekend</a>,`) {
		t.Fatal("expected one escaped pinned card with an inline tag")
	}
	if strings.Contains(page("/?tag=elsewhere"), "Before &lt;trip&gt;") {
		t.Fatal("unrelated pin leaked into tag results")
	}
	filtered := page("/archive?tag=walk&near=West+Lake&q=trip")
	if !strings.Contains(filtered, `href="/archive?near=West&#43;Lake&amp;tag=walk"`) && !strings.Contains(filtered, `href="/archive?near=West+Lake&amp;tag=walk"`) {
		t.Fatal("clearing the search must keep the archive, place and tag")
	}
}
