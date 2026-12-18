package main

import (
	"bufio"
	"context"
	"io"
	"os/exec"
	"testing"
	"time"
)

// Cross actual Swift and Android protocol implementations through the
// production Go wire validator. No user downloads, radios or settings.
func TestRoundTrip(t *testing.T) {
	for _, medium := range []string{"wifi", "bluetooth", "mobile"} {
		t.Run(medium, func(t *testing.T) {
			ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
			defer cancel()
			mac := exec.CommandContext(ctx, "../mac-test", t.TempDir(), medium)
			phone := exec.CommandContext(ctx, "java", "-Djava.awt.headless=true", "-cp", "../classes:../android-json.jar", "local.galaxylink.Phone", medium)
			pipe := func(src, dst *exec.Cmd, fromPhone bool) func() {
				in, err := src.StdoutPipe()
				if err != nil {
					t.Fatal(err)
				}
				out, err := dst.StdinPipe()
				if err != nil {
					t.Fatal(err)
				}
				return func() {
					defer out.Close()
					r := bufio.NewReader(in)
					for {
						line, err := r.ReadBytes('\n')
						if err == io.EOF {
							return
						}
						if err != nil {
							t.Error(err)
							return
						}
						kind, data := frame(line[:len(line)-1], fromPhone)
						if kind == "" || kind == "dropCancel" {
							t.Error("Invalid or canceled transfer")
							return
						}
						if _, err = out.Write(data); err != nil {
							t.Error(err)
							return
						}
					}
				}
			}
			forward := pipe(mac, phone, false)
			back := pipe(phone, mac, true)
			for _, process := range []*exec.Cmd{phone, mac} {
				if err := process.Start(); err != nil {
					t.Fatal(err)
				}
			}
			done := make(chan bool)
			go func() { forward(); close(done) }()
			back()
			<-done
			for _, process := range []*exec.Cmd{phone, mac} {
				if err := process.Wait(); err != nil {
					t.Errorf("%s: %s %v", process.Path, err, ctx.Err())
				}
			}
		})
	}
}
