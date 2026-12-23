#ifndef SPDHOST_USB_H
#define SPDHOST_USB_H

#include <signal.h>
#include <stdint.h>

/* Set by a SIGINT/SIGTERM handler (main.c). Long-running loops in both this
 * file and proto.c check it between tries/chunks/polls and return cleanly
 * instead of dying mid-operation, so the normal exit() path runs and
 * atexit() releases the claimed USB interface — a raw kill-by-signal skips
 * atexit entirely and can leave the next run seeing LIBUSB_ERROR_BUSY. */
extern volatile sig_atomic_t spd_interrupted;

struct spd_usb {
	void *ctx;
	void *handle;
	int ep_in;
	int ep_out;
	int out_mps;
	int in_mps;
	int timeout_ms;
	int gone;          /* last transfer saw a disconnect (NO_DEVICE/IO/PIPE) */
	int stalled;       /* ...and it was a PIPE stall (C9: end_session only) */
	int fd_mode;       /* opened from an existing descriptor, not by scanning */
	int reacquire;     /* try to grab the device again after a reset */
	int reac_left;
	int claimed_iface; /* bulk iface claimed; -1 if none (Termux release) */
	int wrapped_fd;    /* fd handed to libusb_wrap_sys_device; -1 if none.
	                    * libusb never closes it (not even in libusb_close), so
	                    * spdhost does, after libusb_close: see drop_handle(). */
	int sock_mode;     /* P0-5: fd came over --usb-fd-sock; sock_fd is the channel */
	int sock_fd;       /* that connected socket (valid only when sock_mode) */
	int direct_usbfs;  /* 1 when opened via direct /dev/bus/usb/BBB/DDD + wrap_sys_device */
	unsigned vid;
	unsigned pid;
	char self_path[512];
	char last_bus[128]; /* last successful Termux /dev/bus/usb path */
};

/* fd >= 0 adopts a termux-usb descriptor.
 * fd < 0 enumerates vid:pid (desktop; the node must be readable). */
int spd_usb_open(struct spd_usb *u, int fd, unsigned vid, unsigned pid, int timeout_ms);
/* Same as spd_usb_open, polling up to wait_sec seconds for desktop vid:pid arrival. */
int spd_usb_open_wait(struct spd_usb *u, int fd, unsigned vid, unsigned pid,
	int timeout_ms, int wait_sec);
void spd_usb_close(struct spd_usb *u);
void spd_usb_enable_reacquire(struct spd_usb *u, const char *self_path);

/* Called by the process termux-usb starts. Sends TERMUX_USB_FD to sock_path. */
int spd_usb_emit_fd(const char *sock_path, const char *argv_fd);

/* P0-5 --usb-fd-sock (the app's hand-off; README "USB fd socket").
 * Connects to the filesystem-path unix socket PATH, refuses unless the
 * server's SO_PEERCRED uid equals getuid(), sends "HELLO 1\n" and receives
 * the usbfs descriptor via SCM_RIGHTS (recv_fd). Returns that fd and stores
 * the connected socket in *sock_out; -1 on any failure (reason on stderr). */
int spd_usb_sock_get_fd(const char *path, int *sock_out);
/* After spd_usb_open() on that fd: keep the socket as the reacquire channel
 * (REACQ is answered "no" by the P0 app stub). spd_usb_close() closes it. */
void spd_usb_attach_sock(struct spd_usb *u, int sock);
/* Open an initial --usb-fd-sock descriptor with the socket attached immediately.
 * If wrapping or adopting the initial fd fails, tries one REACQ recovery before
 * returning -1 (after closing u). */
int spd_usb_sock_open(struct spd_usb *u, int fd, int sock_fd,
	unsigned vid, unsigned pid, int timeout_ms);

/* Close the dead handle and open the device again.
 * Desktop: scan vid:pid. Termux: ask termux-usb for a new descriptor.
 * --usb-fd-sock: send REACQ over the socket (P0 stub: always "no").
 * Returns 0 on success. */
int spd_usb_reacquire(struct spd_usb *u);

/* SET_CONTROL_LINE_STATE. Smartphone BootROM ignores the first bulk
 * transfer until this control request has been sent. wIndex is 0, which
 * is the CDC control interface, not necessarily the bulk interface. */
int spd_usb_line_state(struct spd_usb *u);

/* CLEAR_FEATURE(ENDPOINT_HALT) on bulk IN+OUT. Only meant to be called from
 * spd_brom_after_line_state() (proto.c), on the BootROM-hello path — not a
 * general-purpose reset for every open/reacquire. See usb.c for why. */
void spd_usb_clear_halts(struct spd_usb *u);

int spd_usb_bulk_send(struct spd_usb *u, const uint8_t *buf, int len);
/* >0 byte count, 0 timeout, -1 disconnect (u->gone set), -2 other error. */
int spd_usb_bulk_recv(struct spd_usb *u, uint8_t *buf, int cap, int timeout_ms);

/* Read-only USB bus scan (`spdhost usb-scan`): enumerates USB devices via
 * libusb_get_device_list with /dev/bus/usb + /sys/bus/usb/devices fallback,
 * printing `bus=<n> dev=<n> vid=<hex4> pid=<hex4> speed=<name> mfg=<str> prod=<str>`
 * (prioritizing vid=1782). Opens no interface; returns 0 even with 0 devices. */
int spd_usb_scan_print(void);

#endif
