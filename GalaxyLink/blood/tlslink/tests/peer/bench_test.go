package peer

import (
	"bufio"
	"bytes"
	"encoding/base64"
	"fmt"
	"os"
	"os/exec"
	"strings"
	"testing"
	"time"
)

// Compares two transports with the same pipe protocol: BENCH=1 HARNESS=<binary> go test -run Bench -v
func TestBench(t *testing.T) {
	if os.Getenv("BENCH") == "" {
		t.Skip("set BENCH=1")
	}
	r := launch(t, "PRIVATE KEY")
	out := bufio.NewReaderSize(r.out, 1<<20)
	line := func() []byte {
		b, err := out.ReadSlice('\n')
		if err != nil {
			t.Fatal(err)
		}
		return b
	}
	line()
	stat := func(what string) {
		pid := fmt.Sprint(r.cmd.Process.Pid)
		ps, _ := exec.Command("ps", "-o", "rss=,time=", "-p", pid).Output()
		fp, _ := exec.Command("footprint", pid).Output()
		for _, l := range strings.Split(string(fp), "\n") {
			if strings.Contains(l, "phys_footprint:") {
				t.Logf("%-22s %s, rss KB and cpu %s", what, strings.TrimSpace(l), strings.TrimSpace(string(ps)))
			}
		}
	}
	stat("listening")
	conn := mustDial(t, r.wifi, client(r.phone))
	line()
	in := bufio.NewReaderSize(conn, 1<<20)
	fromMac := func() []byte {
		for {
			b, err := in.ReadSlice('\n')
			if err != nil {
				t.Fatal(err)
			}
			if string(b) != `{"kind":"ping"}`+"\n" {
				return b
			}
			fmt.Fprintln(conn, `{"kind":"pong"}`)
		}
	}
	in.ReadSlice('\n')
	stat("connected")

	const chunks = 8000
	data := base64.StdEncoding.EncodeToString(bytes.Repeat([]byte{1, 2, 3, 4}, 8192))
	picture := []byte(`{"data":"` + data + `","id":"c5900019-1dbf-40a3-b862-8bb288a1c1dc","kind":"image","offset":0,"size":8388608}` + "\n")
	file := []byte(`{"data":"` + data + `","id":"c5900019-1dbf-40a3-b862-8bb288a1c1dc","kind":"dropChunk","offset":0}` + "\n")
	start := time.Now()
	for _, tc := range []struct {
		name  string
		frame []byte
	}{{"pictures to app", picture}, {"files to app", file}} {
		start = time.Now()
		go func() {
			for i := 0; i < chunks; i++ {
				if i%1000 == 0 { // outlast the silence limit
					fmt.Fprintln(conn, `{"kind":"pong"}`)
				}
				conn.Write(tc.frame)
			}
		}()
		for i := 0; i < chunks; i++ {
			if !bytes.Equal(line(), tc.frame) {
				t.Fatal("altered frame")
			}
		}
		t.Logf("%-22s %.0f MB/s", tc.name, float64(len(tc.frame))*chunks/1e6/time.Since(start).Seconds())
		stat("after " + tc.name)
	}
	// The app paces itself on the phone's acknowledgments, a few chunks at a time.
	const window = 8
	start = time.Now()
	for i := 0; i < chunks; i += window {
		for n := 0; n < window; n++ {
			r.in.Write(file)
		}
		for n := 0; n < window; n++ {
			if !bytes.Equal(fromMac(), file) {
				t.Fatal("altered frame to phone")
			}
		}
	}
	t.Logf("%-22s %.0f MB/s", "files to phone", float64(len(file))*chunks/1e6/time.Since(start).Seconds())
	stat("after files to phone")

	var trips []time.Duration
	start = time.Now()
	for i := 0; i < 5000; i++ {
		at := time.Now()
		fmt.Fprintln(r.in, `{"kind":"probe"}`)
		fromMac()
		fmt.Fprintln(conn, `{"kind":"test"}`)
		line()
		trips = append(trips, time.Since(at))
	}
	t.Logf("probe round trip       %.1f us mean", float64(time.Since(start).Microseconds())/float64(len(trips)))
	stat("after 5000 probes")
}
