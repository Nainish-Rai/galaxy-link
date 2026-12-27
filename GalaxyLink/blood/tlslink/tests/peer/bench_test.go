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
	in.ReadSlice('\n')
	stat("connected")

	const chunks = 8000
	data := base64.StdEncoding.EncodeToString(bytes.Repeat([]byte{1, 2, 3, 4}, 8192))
	frame := []byte(`{"data":"` + data + `","id":"c5900019-1dbf-40a3-b862-8bb288a1c1dc","kind":"image","offset":0,"size":8388608}` + "\n")
	start := time.Now()
	go func() {
		for i := 0; i < chunks; i++ {
			conn.Write(frame)
		}
	}()
	for i := 0; i < chunks; i++ {
		if !bytes.Equal(line(), frame) {
			t.Fatal("altered frame")
		}
	}
	took := time.Since(start)
	t.Logf("phone to app           %.0f MB/s", float64(len(frame))*chunks/1e6/took.Seconds())
	stat("after 350 MB")

	var trips []time.Duration
	start = time.Now()
	for i := 0; i < 5000; i++ {
		at := time.Now()
		fmt.Fprintln(r.in, `{"kind":"probe"}`)
		if _, err := in.ReadSlice('\n'); err != nil {
			t.Fatal(err)
		}
		fmt.Fprintln(conn, `{"kind":"test"}`)
		line()
		trips = append(trips, time.Since(at))
	}
	t.Logf("probe round trip       %.1f us mean", float64(time.Since(start).Microseconds())/float64(len(trips)))
	stat("after 5000 probes")
}
