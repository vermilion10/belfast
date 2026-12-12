package main

import (
	"archive/zip"
	"crypto/md5"
	"encoding/hex"
	"flag"
	"fmt"
	"io"
	"io/fs"
	"os"
	"os/exec"
	"path"
	"path/filepath"
	"sort"
	"strings"
)

const defaultFolders = "props,equips,spweapon,squareicon,shipyardicon,herohrzicon,qicon,iconframe,frame,chatframe,font,furnitureicon,commandericon,livingareacover,chargeicon,painting,medal,skillicon,shiprarity,ui"

const bundlePrefix = "assets/AssetBundles/"

type packWriter interface {
	add(md5sum string, data []byte) error
	close() error
}

type zipPack struct {
	file *os.File
	zw   *zip.Writer
	seen map[string]bool
}

func (p *zipPack) add(md5sum string, data []byte) error {
	if p.seen[md5sum] {
		return nil
	}
	p.seen[md5sum] = true
	w, err := p.zw.CreateHeader(&zip.FileHeader{Name: md5sum, Method: zip.Store})
	if err != nil {
		return err
	}
	_, err = w.Write(data)
	return err
}

func (p *zipPack) close() error {
	if err := p.zw.Close(); err != nil {
		p.file.Close()
		return err
	}
	return p.file.Close()
}

type dirPack struct {
	dir string
}

func (p *dirPack) add(md5sum string, data []byte) error {
	target := filepath.Join(p.dir, md5sum)
	if info, err := os.Stat(target); err == nil && info.Size() == int64(len(data)) {
		return nil
	}
	return os.WriteFile(target, data, 0o644)
}

func (p *dirPack) close() error {
	return nil
}

func main() {
	obb := flag.String("obb", "", "path to a local copy of the game's OBB file")
	serial := flag.String("adb", "", "adb serial of the device running the game, to read its OBB")
	pkg := flag.String("package", "com.YoStarEN.AzurLane", "game package name on the device")
	folders := flag.String("folders", defaultFolders, "comma-separated bundle folders to include")
	out := flag.String("o", "assetpack.zip", "output zip file")
	dir := flag.String("dir", "", "write the bundles into this directory instead of a zip (e.g. <db folder>/assets/pack)")
	flag.Parse()

	if (*obb == "") == (*serial == "") {
		fmt.Fprintln(os.Stderr, "give exactly one of -obb or -adb")
		flag.Usage()
		os.Exit(2)
	}
	wanted := map[string]bool{}
	for _, f := range strings.Split(*folders, ",") {
		if f = strings.Trim(strings.TrimSpace(f), "/"); f != "" {
			wanted[f] = true
		}
	}
	pack, err := openPack(*out, *dir)
	if err != nil {
		fail(err)
	}
	var count int
	var total int64
	add := func(name string, data []byte) error {
		sum := md5.Sum(data)
		count++
		total += int64(len(data))
		return pack.add(hex.EncodeToString(sum[:]), data)
	}
	if *obb != "" {
		err = fromOBB(*obb, wanted, add)
	} else {
		err = fromDevice(*serial, *pkg, wanted, add)
	}
	if err != nil {
		pack.close()
		fail(err)
	}
	if err := pack.close(); err != nil {
		fail(err)
	}
	target := *out
	if *dir != "" {
		target = *dir
	}
	fmt.Printf("%d bundles, %.1f MB written to %s\n", count, float64(total)/(1<<20), target)
}

func openPack(out, dir string) (packWriter, error) {
	if dir != "" {
		if err := os.MkdirAll(dir, 0o755); err != nil {
			return nil, err
		}
		return &dirPack{dir: dir}, nil
	}
	file, err := os.Create(out)
	if err != nil {
		return nil, err
	}
	return &zipPack{file: file, zw: zip.NewWriter(file), seen: map[string]bool{}}, nil
}

func bundleFolder(name string) (string, bool) {
	rest, ok := strings.CutPrefix(name, bundlePrefix)
	if !ok {
		return "", false
	}
	folder, _, found := strings.Cut(rest, "/")
	return folder, found
}

func fromOBB(obb string, wanted map[string]bool, add func(string, []byte) error) error {
	zr, err := zip.OpenReader(obb)
	if err != nil {
		return err
	}
	defer zr.Close()
	for _, entry := range zr.File {
		folder, ok := bundleFolder(entry.Name)
		if !ok || !wanted[folder] || entry.FileInfo().IsDir() {
			continue
		}
		rc, err := entry.Open()
		if err != nil {
			return err
		}
		data, err := io.ReadAll(rc)
		rc.Close()
		if err != nil {
			return fmt.Errorf("%s: %w", entry.Name, err)
		}
		if err := add(entry.Name, data); err != nil {
			return err
		}
	}
	return nil
}

func adb(serial string, args ...string) (string, error) {
	cmd := exec.Command("adb", append([]string{"-s", serial}, args...)...)
	cmd.Env = append(os.Environ(), "MSYS_NO_PATHCONV=1")
	output, err := cmd.CombinedOutput()
	if err != nil {
		return string(output), fmt.Errorf("adb %s: %w: %s", strings.Join(args, " "), err, strings.TrimSpace(string(output)))
	}
	return string(output), nil
}

func fromDevice(serial, pkg string, wanted map[string]bool, add func(string, []byte) error) error {
	listing, err := adb(serial, "shell", "ls /sdcard/Android/obb/"+pkg+"/")
	if err != nil {
		return err
	}
	var obb string
	for _, line := range strings.Fields(listing) {
		if strings.HasPrefix(line, "main.") && strings.HasSuffix(line, ".obb") {
			obb = "/sdcard/Android/obb/" + pkg + "/" + line
		}
	}
	if obb == "" {
		return fmt.Errorf("no main OBB in /sdcard/Android/obb/%s", pkg)
	}
	fmt.Println("reading", obb)
	remote := "/sdcard/Download/belfast-assetpack"
	names := make([]string, 0, len(wanted))
	for folder := range wanted {
		names = append(names, folder)
	}
	sort.Strings(names)
	patterns := make([]string, len(names))
	for i, folder := range names {
		patterns[i] = "'" + bundlePrefix + folder + "/*'"
	}
	if _, err := adb(serial, "shell", "rm -rf "+remote+" && mkdir -p "+remote); err != nil {
		return err
	}
	defer adb(serial, "shell", "rm -rf "+remote)
	if _, err := adb(serial, "shell", "unzip -o -q "+obb+" "+strings.Join(patterns, " ")+" -d "+remote); err != nil {
		return err
	}
	local, err := os.MkdirTemp("", "belfast-assetpack-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(local)
	fmt.Println("pulling bundles from the device")
	if _, err := adb(serial, "pull", remote+"/assets", local); err != nil {
		return err
	}
	return filepath.WalkDir(local, func(file string, d fs.DirEntry, err error) error {
		if err != nil || d.IsDir() {
			return err
		}
		rel, err := filepath.Rel(local, file)
		if err != nil {
			return err
		}
		data, err := os.ReadFile(file)
		if err != nil {
			return err
		}
		return add(path.Join("assets", filepath.ToSlash(rel)), data)
	})
}

func fail(err error) {
	fmt.Fprintln(os.Stderr, "assetpack:", err)
	os.Exit(1)
}
