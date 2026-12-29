// Command carlos-server is the optional self-hosted mailbox of Carlos Travels.
package main

import (
	"context"
	"os"
	"os/signal"
	"syscall"

	"github.com/cortins-05/carlostravels/server/internal/app"
)

func main() {
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()
	os.Exit(app.Run(ctx, os.Args[1:], os.Getenv, os.Stdout, os.Stderr))
}
