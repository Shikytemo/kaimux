/*
 * kaimux-relocate: rewrite Termux's compiled-in prefix inside a bootstrap
 * tree or an extracted .deb.
 *
 * "/data/data/com.termux" and "/data/data/com.kaimux" have the same length,
 * so every replacement is a plain in-place byte swap. That keeps ELF section
 * offsets, string-table offsets, script shebangs and file sizes valid.
 *
 * Build with the Android NDK as a dynamic PIE (`-fPIE -pie`), one binary per
 * ABI. Android's linker (and termux-exec, which preloads into every shell)
 * rejects ET_EXEC helpers, while the helper only needs system libc.
 *
 * GPL-3.0, same as the rest of Kaimux / Termux.
 */
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>

#define OLD_PREFIX "/data/data/com.termux"
#define NEW_PREFIX "/data/data/com.kaimux"
#define PREFIX_LEN 21

static unsigned long files_patched;
static unsigned long files_seen;
static unsigned long replacements;

static int patch_blob(unsigned char *data, size_t size) {
    unsigned long count = 0;
    size_t i = 0;
    while (i + PREFIX_LEN <= size) {
        if (memcmp(data + i, OLD_PREFIX, PREFIX_LEN) == 0) {
            memcpy(data + i, NEW_PREFIX, PREFIX_LEN);
            count++;
            i += PREFIX_LEN;
        } else {
            i++;
        }
    }
    replacements += count;
    return count > 0;
}

static int patch_symlink(const char *path) {
    char target[4096];
    ssize_t len = readlink(path, target, sizeof(target) - 1);
    if (len <= 0) return 0;
    target[len] = 0;
    if (!strstr(target, OLD_PREFIX)) return 0;

    char replacement[4096];
    size_t out = 0;
    for (ssize_t i = 0; i < len;) {
        if (i + PREFIX_LEN <= len && memcmp(target + i, OLD_PREFIX, PREFIX_LEN) == 0) {
            if (out + PREFIX_LEN >= sizeof(replacement)) return 0;
            memcpy(replacement + out, NEW_PREFIX, PREFIX_LEN);
            out += PREFIX_LEN;
            i += PREFIX_LEN;
        } else {
            if (out + 1 >= sizeof(replacement)) return 0;
            replacement[out++] = target[i++];
        }
    }
    replacement[out] = 0;
    unlink(path);
    if (symlink(replacement, path) == 0) {
        files_patched++;
        return 1;
    }
    symlink(target, path);
    return 0;
}

static int patch_file(const char *path, const struct stat *st) {
    files_seen++;
    if (S_ISLNK(st->st_mode)) return patch_symlink(path);
    if (!S_ISREG(st->st_mode) || st->st_size < PREFIX_LEN) return 0;

    int fd = open(path, O_RDWR);
    if (fd < 0) {
        if (chmod(path, st->st_mode | S_IWUSR) != 0) return 0;
        fd = open(path, O_RDWR);
        if (fd < 0) return 0;
    }

    int patched = 0;
    void *map = mmap(NULL, (size_t)st->st_size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (map != MAP_FAILED) {
        patched = patch_blob(map, (size_t)st->st_size);
        if (patched) msync(map, (size_t)st->st_size, MS_SYNC);
        munmap(map, (size_t)st->st_size);
    } else {
        size_t size = (size_t)st->st_size;
        unsigned char *data = malloc(size);
        if (data) {
            if (pread(fd, data, size, 0) == (ssize_t)size) {
                patched = patch_blob(data, size);
                if (patched) pwrite(fd, data, size, 0);
            }
            free(data);
        }
    }

    if (patched) files_patched++;
    chmod(path, st->st_mode);
    close(fd);
    return patched;
}

/* .deb payloads store files under data/data/com.termux/, so the directory
 * itself has to move as well, not just the strings inside its files. */
static int rename_package_dir(const char *path, char *renamed, size_t renamed_size) {
    static const char suffix[] = "/data/data/com.termux";
    size_t len = strlen(path);
    size_t suffix_len = sizeof(suffix) - 1;
    if (len < suffix_len || strcmp(path + len - suffix_len, suffix) != 0) return 0;

    size_t base = len - suffix_len;
    if (base + sizeof("/data/data/com.kaimux") > renamed_size) return 0;
    memcpy(renamed, path, base);
    memcpy(renamed + base, "/data/data/com.kaimux", sizeof("/data/data/com.kaimux"));
    if (rename(path, renamed) != 0) return 0;
    files_patched++;
    return 1;
}

static void walk(const char *dir) {
    DIR *d = opendir(dir);
    if (!d) return;
    struct dirent *entry;
    while ((entry = readdir(d)) != NULL) {
        if (strcmp(entry->d_name, ".") == 0 || strcmp(entry->d_name, "..") == 0) continue;
        char path[4096];
        int written = snprintf(path, sizeof(path), "%s/%s", dir, entry->d_name);
        if (written <= 0 || (size_t)written >= sizeof(path)) continue;

        struct stat st;
        if (lstat(path, &st) != 0) continue;
        if (S_ISDIR(st.st_mode)) {
            char renamed[4096];
            if (rename_package_dir(path, renamed, sizeof(renamed))) walk(renamed);
            else walk(path);
        } else patch_file(path, &st);
    }
    closedir(d);
}

int main(int argc, char **argv) {
    if (argc != 2) {
        fprintf(stderr, "usage: kaimux-relocate <root-dir>\n");
        return 2;
    }
    struct stat st;
    if (stat(argv[1], &st) != 0 || !S_ISDIR(st.st_mode)) {
        fprintf(stderr, "kaimux-relocate: not a directory: %s\n", argv[1]);
        return 2;
    }
    walk(argv[1]);
    fprintf(stderr, "kaimux-relocate: %lu files scanned, %lu rewritten, %lu references\n",
        files_seen, files_patched, replacements);
    return 0;
}
