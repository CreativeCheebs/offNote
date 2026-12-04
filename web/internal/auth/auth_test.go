package auth

import (
	"sync"
	"testing"
)

func TestFirstUserIsAdmin(t *testing.T) {
	dir := t.TempDir()
	sqldb, err := Open(dir)
	if err != nil {
		t.Fatal(err)
	}
	defer sqldb.Close()

	u, err := Register(sqldb, "one", "password123")
	if err != nil {
		t.Fatal(err)
	}
	if !u.IsAdmin {
		t.Fatal("first user must be admin")
	}
	// Second user is not.
	u2, err := Register(sqldb, "two", "password123")
	if err != nil {
		t.Fatal(err)
	}
	if u2.IsAdmin {
		t.Fatal("second user must not be admin")
	}
	// Device tokens: mint once, read many, revoke once.
	raw, err := MintDevice(sqldb, u.ID, "phone", 365)
	if err != nil || raw == "" {
		t.Fatal(err)
	}
	if _, err := DeviceFromToken(sqldb, raw); err != nil {
		t.Fatal(err)
	}
	devs, err := Devices(sqldb, u.ID)
	if err != nil || len(devs) != 1 || devs[0].Revoked {
		t.Fatalf("device list wrong: %+v %v", devs, err)
	}
	RevokeDevice(sqldb, u.ID, devs[0].ID)
	if _, err := DeviceFromToken(sqldb, raw); err == nil {
		t.Fatal("revoked token must fail")
	}
	// Pairing: mint, redeem once, second redeem fails the same way.
	code, _, err := NewPairingCode(sqldb, u.ID, 10)
	if err != nil {
		t.Fatal(err)
	}
	ru, rraw, err := RedeemPairing(sqldb, code, "tablet", 365)
	if err != nil || rraw == "" || ru.Username != "one" {
		t.Fatalf("redeem failed: %+v %v", ru, err)
	}
	if _, _, err := RedeemPairing(sqldb, code, "tablet", 365); err == nil {
		t.Fatal("a code works exactly once")
	}
	if _, _, err := RedeemPairing(sqldb, "nope", "x", 365); err == nil {
		t.Fatal("unknown code must fail")
	}
	if err := RevokeDeviceToken(sqldb, rraw); err != nil {
		t.Fatal(err)
	}
	if _, err := DeviceFromToken(sqldb, rraw); err == nil {
		t.Fatal("self-revoked device token must fail")
	}

	// Login works, wrong password does not.
	if _, err := Login(sqldb, "one", "password123"); err != nil {
		t.Fatal(err)
	}
	if _, err := Login(sqldb, "one", "wrong"); err == nil {
		t.Fatal("wrong password must fail")
	}
	// Duplicate names are refused without leaking the hash.
	if _, err := Register(sqldb, "one", "password123"); err == nil {
		t.Fatal("duplicate username must fail")
	}
	// Sessions round-trip and end.
	token, err := NewSession(sqldb, u.ID)
	if err != nil {
		t.Fatal(err)
	}
	if back, err := FromSession(sqldb, token); err != nil || back.Username != "one" {
		t.Fatalf("session lookup failed: %+v %v", back, err)
	}
	staleCode, _, err := NewPairingCode(sqldb, u.ID, 10)
	if err != nil {
		t.Fatal(err)
	}
	pendingCode, _, err := NewPairingCode(sqldb, u.ID, 10)
	if err != nil {
		t.Fatal(err)
	}
	if _, _, err := RedeemPairing(sqldb, staleCode, "old tablet", 365); err == nil {
		t.Fatal("issuing a new code must invalidate the previous pending code")
	}
	if err := EndAllSessions(sqldb, u.ID); err != nil {
		t.Fatal(err)
	}
	if _, err := FromSession(sqldb, token); err == nil {
		t.Fatal("session must be ended everywhere")
	}
	if _, err := DeviceFromToken(sqldb, raw); err == nil {
		t.Fatal("device token must be revoked by sign out everywhere")
	}
	if _, _, err := RedeemPairing(sqldb, pendingCode, "tablet", 365); err == nil {
		t.Fatal("pending pairing code must be invalidated by sign out everywhere")
	}
	secondSession, err := NewSession(sqldb, u2.ID)
	if err != nil {
		t.Fatal(err)
	}
	EndSession(sqldb, secondSession)
	if _, err := FromSession(sqldb, secondSession); err == nil {
		t.Fatal("ended session must fail")
	}
	// Short passwords are refused.
	if _, err := Register(sqldb, "x", "short"); err == nil {
		t.Fatal("short password must fail")
	}
}

func TestPairingCodeCanBeRedeemedOnlyOnceConcurrently(t *testing.T) {
	sqldb, err := Open(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer sqldb.Close()
	u, err := Register(sqldb, "pair-race", "pairing-password")
	if err != nil {
		t.Fatal(err)
	}
	code, _, err := NewPairingCode(sqldb, u.ID, 10)
	if err != nil {
		t.Fatal(err)
	}

	var wg sync.WaitGroup
	results := make(chan error, 2)
	for i := 0; i < 2; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			_, _, err := RedeemPairing(sqldb, code, "desktop", 365)
			results <- err
		}()
	}
	wg.Wait()
	close(results)
	successes := 0
	for err := range results {
		if err == nil {
			successes++
		}
	}
	if successes != 1 {
		t.Fatalf("successful concurrent redemptions = %d, want exactly one", successes)
	}
	devices, err := Devices(sqldb, u.ID)
	if err != nil || len(devices) != 1 {
		t.Fatalf("devices after concurrent redemption = %d, err=%v; want exactly one", len(devices), err)
	}
}
