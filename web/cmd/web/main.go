// Command web runs the Offnote web companion: login, notes list with tag
// and date filters, map counts and per-user settings, all in SQLite.
//
//	Data:  OFFNOTE_DATA (default ./data) holds auth.db + notes/user_<id>.db.
//	Listen: OFFNOTE_ADDR (default :8080).
package main

import (
	"log"
	"net/http"
	"os"
	"time"

	"offnote-web/internal/auth"
	"offnote-web/internal/handler"
)

// --healthcheck is the Docker HEALTHCHECK probe: scratch images have no
// shell or curl, so the binary checks itself.
func healthcheck() {
	resp, err := http.Get("http://localhost:8080/health")
	if err != nil || resp.StatusCode != 200 {
		os.Exit(1)
	}
	resp.Body.Close()
	os.Exit(0)
}

func main() {
	if len(os.Args) > 1 && os.Args[1] == "--healthcheck" {
		healthcheck()
	}
	dataDir := os.Getenv("OFFNOTE_DATA")
	if dataDir == "" {
		dataDir = "./data"
	}
	addr := os.Getenv("OFFNOTE_ADDR")
	if addr == "" {
		addr = ":8080"
	}
	authDB, err := auth.Open(dataDir)
	if err != nil {
		log.Fatalf("auth db: %v", err)
	}
	srv, err := handler.New(authDB, dataDir)
	if err != nil {
		log.Fatalf("templates: %v", err)
	}
	log.Printf("offnote web on %s (data %s)", addr, dataDir)
	// No WriteTimeout: audio downloads may be long. Uploads get their own
	// read deadline in the attachment handler.
	httpSrv := &http.Server{
		Addr:              addr,
		Handler:           srv.Mux,
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       120 * time.Second,
	}
	log.Fatal(httpSrv.ListenAndServe())
}
