package notes

import (
	"database/sql"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
)

func userDB(t *testing.T) *sql.DB {
	t.Helper()
	sqldb, err := Open(t.TempDir(), 1)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { sqldb.Close() })
	return sqldb
}

func TestSyncCursorIncludesLateAndArchivedNotes(t *testing.T) {
	db := userDB(t)
	_, _, err := Push(db, []SyncNote{{UUID: "one", Body: "first", CreatedAt: "2026-01-01T00:00:00Z"}, {UUID: "two", Body: "second", CreatedAt: "2026-01-01T00:00:00Z"}})
	if err != nil {
		t.Fatal(err)
	}
	page, cursor, err := PullAfter(db, 0, 1)
	if err != nil || len(page) != 1 || page[0].UUID != "one" {
		t.Fatalf("first page: %+v %v", page, err)
	}
	page, cursor, err = PullAfter(db, cursor, 1)
	if err != nil || len(page) != 1 || page[0].UUID != "two" {
		t.Fatalf("second page: %+v %v", page, err)
	}
	_, _, err = Push(db, []SyncNote{{UUID: "late", Body: "offline", CreatedAt: "2001-01-01T00:00:00Z"}})
	if err != nil {
		t.Fatal(err)
	}
	if _, err = db.Exec(`UPDATE notes SET archived = 1 WHERE uuid = 'late'`); err != nil {
		t.Fatal(err)
	}
	page, _, err = PullAfter(db, cursor, 1)
	if err != nil || len(page) != 1 || page[0].UUID != "late" {
		t.Fatalf("late page: %+v %v", page, err)
	}
}

func TestExtractTags(t *testing.T) {
	got := ExtractTags("call mom #errand, and #Work! again #errand")
	want := []string{"errand", "Work"}
	if len(got) != len(want) || got[0] != want[0] || got[1] != want[1] {
		t.Fatalf("got %v want %v", got, want)
	}
	if len(ExtractTags("email a#b.com")) != 0 {
		t.Fatal("mid-word # must not be a tag")
	}
}

func TestIngestListAndAutoTag(t *testing.T) {
	sqldb := userDB(t)
	if _, err := Ingest(sqldb, "Buy milk #groceries", "Home", nil, nil, "web"); err != nil {
		t.Fatal(err)
	}
	// Known tag "groceries" now exists: a later note mentioning the word
	// gets it automatically.
	if _, err := Ingest(sqldb, "Groceries: milk is on sale", "", nil, nil, "web"); err != nil {
		t.Fatal(err)
	}
	items, total, err := List(sqldb, Filter{})
	if err != nil {
		t.Fatal(err)
	}
	if total != 2 || len(items) != 2 {
		t.Fatalf("got %d/%d want 2/2", len(items), total)
	}
	// Newest first.
	if items[0].Body != "Groceries: milk is on sale" {
		t.Fatalf("order wrong: %v", items[0].Body)
	}
	if len(items[0].AutoTags) != 1 || items[0].AutoTags[0] != "groceries" {
		t.Fatalf("auto-tag missing: %+v", items[0])
	}
	if len(items[1].Tags) != 1 || items[1].Tags[0] != "groceries" {
		t.Fatalf("explicit tag missing: %+v", items[1])
	}
	// Tag filter is AND: both tags must match.
	items, total, _ = List(sqldb, Filter{Tags: []string{"groceries"}})
	if total != 2 {
		t.Fatalf("tag filter got %d want 2", total)
	}
	items, total, _ = List(sqldb, Filter{Tags: []string{"groceries", "nope"}})
	if total != 0 || len(items) != 0 {
		t.Fatalf("AND filter got %d want 0", total)
	}
	// Search + location.
	items, total, _ = List(sqldb, Filter{Query: "milk"})
	if total != 2 {
		t.Fatalf("search got %d want 2", total)
	}
	items, total, _ = List(sqldb, Filter{Near: "Home"})
	if total != 1 || items[0].Location != "Home" {
		t.Fatalf("near filter wrong: %+v", items)
	}
	// Tag counts.
	tc, _ := TagCounts(sqldb)
	if len(tc) != 1 || tc[0].Name != "groceries" || tc[0].Count != 2 {
		t.Fatalf("counts wrong: %+v", tc)
	}
	lc, _ := LocationCounts(sqldb)
	if len(lc) != 1 || lc[0].Name != "Home" || lc[0].Count != 1 {
		t.Fatalf("locations wrong: %+v", lc)
	}
	// Date filter matches the UTC day prefix.
	items, total, _ = List(sqldb, Filter{Date: "1999-01-01"})
	if total != 0 {
		t.Fatalf("date filter got %d want 0", total)
	}
}

func TestIndexBatchAgainstMockService(t *testing.T) {
	sqldb := userDB(t)
	if _, err := Ingest(sqldb, "first note", "", nil, nil, "web"); err != nil {
		t.Fatal(err)
	}
	if _, err := Ingest(sqldb, "second note", "", nil, nil, "web"); err != nil {
		t.Fatal(err)
	}
	var calls int
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		calls++
		var in struct {
			Model string   `json:"model"`
			Input []string `json:"input"`
		}
		if err := json.NewDecoder(r.Body).Decode(&in); err != nil {
			t.Error(err)
		}
		data := make([]map[string]interface{}, len(in.Input))
		for i := range in.Input {
			data[i] = map[string]interface{}{"embedding": []float32{0.5, 0.5}, "index": i}
		}
		json.NewEncoder(w).Encode(map[string]interface{}{"data": data})
	}))
	defer srv.Close()

	done, err := IndexAll(sqldb, srv.URL, "mock")
	if err != nil || done != 2 || calls != 1 {
		t.Fatalf("indexed=%d calls=%d err=%v", done, calls, err)
	}
	missing, err := MissingEmbeddings(sqldb, 10)
	if err != nil || len(missing) != 0 {
		t.Fatalf("backlog remains: %+v %v", missing, err)
	}
	// Second run is a no-op without new HTTP calls.
	done, err = IndexAll(sqldb, srv.URL, "mock")
	if err != nil || done != 0 || calls != 1 {
		t.Fatalf("repeat run: indexed=%d calls=%d err=%v", done, calls, err)
	}
}

func TestCosine(t *testing.T) {
	if Cosine([]float32{1, 0}, []float32{1, 0}) != 1 {
		t.Fatal("identical vectors must score 1")
	}
	if Cosine([]float32{1, 0}, []float32{0, 1}) != 0 {
		t.Fatal("orthogonal vectors must score 0")
	}
	if Cosine(nil, []float32{1}) != -2 || Cosine([]float32{1}, []float32{1, 2}) != -2 {
		t.Fatal("empty/mismatched vectors must sink")
	}
}

func TestRankSemantic(t *testing.T) {
	sqldb := userDB(t)
	if _, err := Ingest(sqldb, "cats sleep all day", "", nil, nil, "web"); err != nil {
		t.Fatal(err)
	}
	if _, err := Ingest(sqldb, "quantum field theory", "", nil, nil, "web"); err != nil {
		t.Fatal(err)
	}
	// Fake 2-D vectors: note 1 ~ (1,0), note 2 ~ (0,1).
	sqldb.Exec(`INSERT INTO embeddings_reserved (note_id, model, dim, vec) VALUES (1, 'test', 2, ?)`, encodeVec([]float32{1, 0}))
	sqldb.Exec(`INSERT INTO embeddings_reserved (note_id, model, dim, vec) VALUES (2, 'test', 2, ?)`, encodeVec([]float32{0, 1}))
	cands, _, err := List(sqldb, Filter{})
	if err != nil {
		t.Fatal(err)
	}
	ranked := RankSemantic(sqldb, []float32{0.9, 0.1}, cands)
	if len(ranked) != 2 || ranked[0].ID != 1 || ranked[1].ID != 2 {
		t.Fatalf("wrong order: %+v", ranked)
	}
	// A candidate with no vector sinks below scored ones.
	if _, err := Ingest(sqldb, "no vector here", "", nil, nil, "web"); err != nil {
		t.Fatal(err)
	}
	cands, _, _ = List(sqldb, Filter{})
	ranked = RankSemantic(sqldb, []float32{0.9, 0.1}, cands)
	if ranked[2].Body != "no vector here" {
		t.Fatalf("unindexed note must sink: %+v", ranked)
	}
}

func TestArchiveHidesButSearchFinds(t *testing.T) {
	sqldb := userDB(t)
	id, err := Ingest(sqldb, "old note #x", "", nil, nil, "web")
	if err != nil {
		t.Fatal(err)
	}
	if err := Archive(sqldb, id); err != nil {
		t.Fatal(err)
	}
	_, total, _ := List(sqldb, Filter{})
	if total != 0 {
		t.Fatalf("archived must leave the main list, got %d", total)
	}
	items, total, err := List(sqldb, Filter{Query: "old", WithArchived: true})
	if err != nil || total != 1 {
		t.Fatalf("search must find archived: %d %v", total, err)
	}
	if !items[0].Archived {
		t.Fatal("archived flag must round-trip")
	}
	if err := Unarchive(sqldb, id); err != nil {
		t.Fatal(err)
	}
	_, total, _ = List(sqldb, Filter{})
	if total != 1 {
		t.Fatalf("unarchived must return, got %d", total)
	}
}

func TestPinsSection(t *testing.T) {
	sqldb := userDB(t)
	var ids []int64
	for _, b := range []string{"one", "two", "three"} {
		id, err := Ingest(sqldb, b, "", nil, nil, "web")
		if err != nil {
			t.Fatal(err)
		}
		ids = append(ids, id)
	}
	if err := Pin(sqldb, ids[0]); err != nil {
		t.Fatal(err)
	}
	if err := Pin(sqldb, ids[2]); err != nil {
		t.Fatal(err)
	}
	pinned, err := PinnedSection(sqldb, 8)
	if err != nil || len(pinned) != 2 {
		t.Fatalf("want 2 pinned, got %d %v", len(pinned), err)
	}
	if pinned[0].ID != ids[2] {
		t.Fatal("newest pin first")
	}
	if err := Archive(sqldb, ids[2]); err != nil {
		t.Fatal(err)
	}
	pinned, _ = PinnedSection(sqldb, 8)
	if len(pinned) != 1 || pinned[0].ID != ids[0] {
		t.Fatalf("archiving must unpin: %+v", pinned)
	}
}

func TestSavedSearchesRoundTrip(t *testing.T) {
	sqldb := userDB(t)
	if err := SaveSearch(sqldb, "", "tag=x"); err == nil {
		t.Fatal("nameless search must fail")
	}
	if err := SaveSearch(sqldb, "Work", "tag=work&mode=semantic"); err != nil {
		t.Fatal(err)
	}
	all, err := SavedSearches(sqldb)
	if err != nil || len(all) != 1 || all[0].Query != "tag=work&mode=semantic" {
		t.Fatalf("round trip failed: %+v %v", all, err)
	}
	if err := DeleteSearch(sqldb, all[0].ID); err != nil {
		t.Fatal(err)
	}
	all, _ = SavedSearches(sqldb)
	if len(all) != 0 {
		t.Fatal("delete must remove")
	}
}

func TestFtsSpecialCharsDoNotError(t *testing.T) {
	sqldb := userDB(t)
	if _, err := Ingest(sqldb, "plain note here", "", nil, nil, "web"); err != nil {
		t.Fatal(err)
	}
	for _, q := range []string{`"`, `(`, `*`, `OR`, `a"b`, `near:`} {
		if _, _, err := List(sqldb, Filter{Query: q}); err != nil {
			t.Fatalf("query %q errored: %v", q, err)
		}
	}
}

func TestUntaggedInbox(t *testing.T) {
	sqldb := userDB(t)
	if _, err := Ingest(sqldb, "tagged #t", "", nil, nil, "web"); err != nil {
		t.Fatal(err)
	}
	if _, err := Ingest(sqldb, "bare thought", "", nil, nil, "web"); err != nil {
		t.Fatal(err)
	}
	_, total, _ := List(sqldb, Filter{Untagged: true})
	if total != 1 {
		t.Fatalf("inbox must hold only untagged, got %d", total)
	}
}

func TestMergeRanked(t *testing.T) {
	kw := []Note{{ID: 1}, {ID: 2}}
	sem := []Note{{ID: 2}, {ID: 3}}
	got := MergeRanked(kw, sem)
	if len(got) != 3 || got[0].ID != 1 || got[1].ID != 2 || got[2].ID != 3 {
		t.Fatalf("keyword first, deduped: %+v", got)
	}
	if len(MergeRanked(nil, sem)) != 2 || len(MergeRanked(kw, nil)) != 2 {
		t.Fatal("either side may be empty")
	}
}

func TestOrderDirection(t *testing.T) {
	sqldb := userDB(t)
	for _, b := range []string{"first", "second"} {
		if _, err := Ingest(sqldb, b, "", nil, nil, "web"); err != nil {
			t.Fatal(err)
		}
	}
	items, _, err := List(sqldb, Filter{Order: "asc"})
	if err != nil || len(items) != 2 || items[0].Body != "first" {
		t.Fatalf("asc must be oldest first: %+v %v", items, err)
	}
	items, _, _ = List(sqldb, Filter{})
	if items[0].Body != "second" {
		t.Fatalf("default must be newest first: %+v", items)
	}
}

func TestSettingsRoundTrip(t *testing.T) {
	sqldb := userDB(t)
	if GetSetting(sqldb, "page_size", "20") != "20" {
		t.Fatal("default wrong")
	}
	if err := SetSetting(sqldb, "page_size", "50"); err != nil {
		t.Fatal(err)
	}
	if GetSetting(sqldb, "page_size", "20") != "50" {
		t.Fatal("round trip failed")
	}
}
