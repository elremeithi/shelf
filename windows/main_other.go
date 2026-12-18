//go:build !windows

// A development build for Linux and macOS: the sync engine and the settings
// page without the Windows window and tray. It prints the page's address.
package main

import (
	"flag"
	"fmt"
	"log"
	"os"
	"path/filepath"

	"shelfsync/core"
)

func main() {
	home, _ := os.UserConfigDir()
	dir := flag.String("data", filepath.Join(home, "ShelfSync"), "settings folder")
	flag.Parse()
	cfg, err := core.LoadConfig(*dir)
	if err != nil {
		log.Fatal(err)
	}
	app := core.NewApp(cfg, version)
	app.Start()
	ui, err := core.StartUI(app)
	if err != nil {
		log.Fatal(err)
	}
	fmt.Println(ui.URL())
	select {}
}
