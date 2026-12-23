#define _GNU_SOURCE

#include "usb.h"
#include "usb_list.h"
#include "util.h"

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <unistd.h>
#include <time.h>

#include <libusb-1.0/libusb.h>

/* SPDHOST_USB_CAPS=1: the usbfs capability probe (usb_caps_probe below). The
 * ioctl and the flag values are the kernel's uapi (linux/usbdevice_fs.h);
 * each one is defined here when a toolchain's headers lack it, so the arm32
 * and arm64 musl cross builds compile either way. */
#include <sys/ioctl.h>
#if defined(__linux__) && defined(__has_include)
#if __has_include(<linux/usbdevice_fs.h>)
#include <linux/usbdevice_fs.h>
#endif
#endif
#ifndef USBDEVFS_GET_CAPABILITIES
#define USBDEVFS_GET_CAPABILITIES _IOR('U', 26, unsigned int)
#endif
#ifndef USBDEVFS_CAP_ZERO_PACKET
#define USBDEVFS_CAP_ZERO_PACKET 0x01
#endif
#ifndef USBDEVFS_CAP_BULK_CONTINUATION
#define USBDEVFS_CAP_BULK_CONTINUATION 0x02
#endif
#ifndef USBDEVFS_CAP_NO_PACKET_SIZE_LIM
#define USBDEVFS_CAP_NO_PACKET_SIZE_LIM 0x04
#endif
#ifndef USBDEVFS_CAP_BULK_SCATTER_GATHER
#define USBDEVFS_CAP_BULK_SCATTER_GATHER 0x08
#endif
#ifndef USBDEVFS_CAP_REAP_AFTER_DISCONNECT
#define USBDEVFS_CAP_REAP_AFTER_DISCONNECT 0x10
#endif
#ifndef USBDEVFS_CAP_MMAP
#define USBDEVFS_CAP_MMAP 0x20
#endif
#ifndef USBDEVFS_CAP_DROP_PRIVILEGES
#define USBDEVFS_CAP_DROP_PRIVILEGES 0x40
#endif

static void die_usb(const char *what, int err)
{
	fprintf(stderr, "%s: %s\n", what, libusb_error_name(err));
	exit(1);
}

/* Termux:API keeps the wrapped usbfs FD open across process exit, so an
 * unreleased claim can survive and make the next claim return BUSY. Track the
 * live handle for atexit and for close/reacq. */
static struct spd_usb *g_live_usb;

static void release_claimed(struct spd_usb *u)
{
	if (!u || !u->handle || u->claimed_iface < 0)
		return;
	libusb_release_interface(u->handle, u->claimed_iface);
	u->claimed_iface = -1;
}

static void atexit_release(void)
{
	if (g_live_usb)
		release_claimed(g_live_usb);
}

/* Drop the libusb handle, then the descriptor it was wrapped around.
 * libusb_wrap_sys_device() does not take ownership of the fd and
 * libusb_close() leaves it open (libusb docs), so a wrapped fd is ours to
 * close. Order matters: libusb_close() first, so the fd is never closed
 * under a live handle, then close() once and forget it (-1), so it is never
 * closed twice. The scan path (libusb_open*) has wrapped_fd -1: libusb owns
 * that fd and closes it in libusb_close(). */
static void drop_handle(struct spd_usb *u)
{
	if (u->handle) {
		libusb_close(u->handle);
		u->handle = NULL;
	}
	if (u->wrapped_fd >= 0) {
		close(u->wrapped_fd);
		u->wrapped_fd = -1;
	}
}

/* A3/B1 soft breadcrumbs: SPDHOST_BROM_TRACE=1 (Allow→hello timing). */
static int brom_trace_on(void)
{
	const char *e = getenv("SPDHOST_BROM_TRACE");
	return e && e[0] && e[0] != '0';
}

/* Kill switch for the three pieces of extra control/bulk traffic below.
 *
 * All three are ON by default. That is deliberate: it is the configuration of
 * spdhost-exp-write-a6cb72d, the build a real phone was detected and flashed
 * with. An earlier change turned them off on the theory that the vendor
 * reference (spd_dump/common.c) never sends them, and every release after that
 * detected the device and then timed out — so the reference is not the last
 * word here, and matching the known-good build is.
 *
 * SPDHOST_NO_CLEAR_HALT=1, SPDHOST_NO_SET_CONFIG=1 and SPDHOST_NO_SEND_ZLP=1
 * each turn one back off for A/B testing on a host that dislikes it. Nothing
 * turns them off by accident: only a var set to a non-empty, non-"0" value
 * counts, exactly as SPDHOST_NO_CLEAR_HALT always has. */
static int extra_off(const char *no_name)
{
	const char *e = getenv(no_name);
	return e && e[0] && e[0] != '0';
}


/* EXPERIMENT (item 3): one-line device summary for BootROM debugging.
 * Only printed with SPDHOST_BROM_TRACE=1 or --verbose-style trace. */
static const char *speed_name(int sp)
{
	switch (sp) {
	case LIBUSB_SPEED_LOW: return "low";
	case LIBUSB_SPEED_FULL: return "full";
	case LIBUSB_SPEED_HIGH: return "high";
	case LIBUSB_SPEED_SUPER: return "super";
	case LIBUSB_SPEED_SUPER_PLUS: return "super+";
	default: return "unknown";
	}
}

static void trace_device(struct spd_usb *u)
{
	libusb_device *dev = libusb_get_device(u->handle);
	struct libusb_device_descriptor d;
	int cfg = -1;

	if (libusb_get_device_descriptor(dev, &d) < 0)
		return;
	(void)libusb_get_configuration(u->handle, &cfg);
	fprintf(stderr,
		"brom: dev speed=%s bcdUSB=%x.%02x class=%02x cfg=%d iface=%d "
		"ep_out=0x%02x(mps %d) ep_in=0x%02x(mps %d) ep0_mps=%d\n",
		speed_name(libusb_get_device_speed(dev)),
		(unsigned)(d.bcdUSB >> 8), (unsigned)(d.bcdUSB & 0xff),
		d.bDeviceClass, cfg, u->claimed_iface,
		u->ep_out, u->out_mps, u->ep_in, u->in_mps, d.bMaxPacketSize0);
}

/* CLEAR_FEATURE(ENDPOINT_HALT) on both bulk endpoints, called only from
 * spd_brom_after_line_state() — i.e. only on the BootROM-hello path, after
 * line-state, never from every open/reacquire.
 *
 * Also resets the data toggle on both sides, which rules out a toggle mismatch
 * after an earlier cancelled transfer. Errors are not fatal (some BootROMs
 * stall the request) but are always printed, trace or not.
 * Disable for A/B testing with SPDHOST_NO_CLEAR_HALT=1. */
void spd_usb_clear_halts(struct spd_usb *u)
{
	const char *off = getenv("SPDHOST_NO_CLEAR_HALT");
	int ei, eo;

	if (!u || !u->handle)
		return;
	if (off && off[0] && off[0] != '0') {
		if (brom_trace_on())
			fprintf(stderr, "brom: clear_halt skipped (SPDHOST_NO_CLEAR_HALT)\n");
		return;
	}
	ei = libusb_clear_halt(u->handle, (unsigned char)u->ep_in);
	eo = libusb_clear_halt(u->handle, (unsigned char)u->ep_out);
	if (brom_trace_on())
		fprintf(stderr, "brom: clear_halt in=%s out=%s @%lldms\n",
			libusb_error_name(ei), libusb_error_name(eo), spd_mono_ms());
	else if (ei < 0 || eo < 0)
		fprintf(stderr, "brom: clear_halt in=%s out=%s\n",
			libusb_error_name(ei), libusb_error_name(eo));
}

static int claim_bulk(struct spd_usb *u)
{
	libusb_device_handle *h = u->handle;
	struct libusb_config_descriptor *cfg = NULL;
	int i, k, err, found = 0;

	err = libusb_get_config_descriptor(libusb_get_device(h), 0, &cfg);
	if (err < 0) {
		fprintf(stderr, "config descriptor: %s\n", libusb_error_name(err));
		return -1;
	}

	for (k = 0; k < cfg->bNumInterfaces && !found; k++) {
		const struct libusb_interface *iface = cfg->interface + k;
		const struct libusb_interface_descriptor *alt;
		int in = -1, out = -1, mps = 0, inmps = 0, num;

		if (iface->num_altsetting < 1)
			continue;
		alt = iface->altsetting;
		for (i = 0; i < alt->bNumEndpoints; i++) {
			const struct libusb_endpoint_descriptor *ep = alt->endpoint + i;
			int pkt;
			if ((ep->bmAttributes & 0x3) != LIBUSB_TRANSFER_TYPE_BULK)
				continue;
			/* Bits 11-12 are transactions per microframe, not size. */
			pkt = ep->wMaxPacketSize & 0x7ff;
			if (ep->bEndpointAddress & 0x80) {
				if (in >= 0) {
					fprintf(stderr, "more than one bulk IN\n");
					libusb_free_config_descriptor(cfg);
					return -1;
				}
				in = ep->bEndpointAddress;
				inmps = pkt;
			} else {
				if (out >= 0) {
					fprintf(stderr, "more than one bulk OUT\n");
					libusb_free_config_descriptor(cfg);
					return -1;
				}
				out = ep->bEndpointAddress;
				mps = pkt;
			}
		}
		if (in < 0 || out < 0)
			continue;

		num = alt->bInterfaceNumber;
		err = libusb_kernel_driver_active(h, num);
		if (err > 0) {
			err = libusb_detach_kernel_driver(h, num);
			if (err < 0 && err != LIBUSB_ERROR_NOT_SUPPORTED && err != LIBUSB_ERROR_NOT_FOUND) {
				fprintf(stderr, "detach: %s\n", libusb_error_name(err));
				libusb_free_config_descriptor(cfg);
				return -1;
			}
		}
		err = libusb_claim_interface(h, num);
		if (!u->fd_mode && err == LIBUSB_ERROR_BUSY) {
			if (libusb_detach_kernel_driver(h, num) == 0)
				err = libusb_claim_interface(h, num);
		}
		if (err < 0) {
			fprintf(stderr, "claim interface %d: %s\n", num, libusb_error_name(err));
			if (err == LIBUSB_ERROR_BUSY) {
				fprintf(stderr,
					"interface %d is busy: a previous run or another app still holds it.\n"
					"Unplug the device, replug it into download mode and retry.\n",
					num);
			}
			libusb_free_config_descriptor(cfg);
			return -1;
		}
		u->ep_in = in;
		u->ep_out = out;
		u->out_mps = mps;
		u->in_mps = inmps;
		u->claimed_iface = num;
		found = 1;
	}
	libusb_free_config_descriptor(cfg);
	if (!found) {
		fprintf(stderr, "no bulk IN/OUT pair on the device\n");
		return -1;
	}
	if (brom_trace_on()) {
		trace_device(u);
		fprintf(stderr, "brom: open/claim done @%lldms\n", spd_mono_ms());
	}
	return 0;
}

static int accept_vendor(struct spd_usb *u, int strict_pid)
{
	struct libusb_device_descriptor d;
	int err = libusb_get_device_descriptor(libusb_get_device(u->handle), &d);
	if (err < 0) {
		fprintf(stderr, "device descriptor: %s\n", libusb_error_name(err));
		return -1;
	}
	fprintf(stderr, "usb %04x:%04x\n", d.idVendor, d.idProduct);
	if (d.idVendor != u->vid) {
		fprintf(stderr, "refusing device: vendor is not %04x\n", u->vid);
		return -1;
	}
	if (strict_pid && u->pid && d.idProduct != u->pid) {
		fprintf(stderr, "refusing device: product is %04x, wanted %04x\n",
			d.idProduct, u->pid);
		return -1;
	}
	if (u->pid && d.idProduct != u->pid)
		fprintf(stderr, "note: product %04x (opened as %04x)\n", d.idProduct, u->pid);
	return 0;
}

static int adopt(struct spd_usb *u, libusb_device_handle *h, int strict_pid)
{
	int err, cfg = 0;
	u->handle = h;
	u->gone = 0;
	u->stalled = 0;
	/* A device that arrives unconfigured cannot be claimed; this is what
	 * fixes it. On by default since a6cb72d. SPDHOST_NO_SET_CONFIG=1 skips it
	 * for a host that dislikes the re-enumeration. */
	if (!extra_off("SPDHOST_NO_SET_CONFIG")) {
		err = libusb_get_configuration(h, &cfg);
		if (err == 0 && cfg == 0) {
			err = libusb_set_configuration(h, 1);
			if (err < 0 && err != LIBUSB_ERROR_NOT_SUPPORTED && err != LIBUSB_ERROR_BUSY)
				fprintf(stderr, "warning: set_configuration: %s\n", libusb_error_name(err));
		}
	}
	if (accept_vendor(u, strict_pid) || claim_bulk(u)) {
		/* claim failed: nothing to release. accept_vendor fail: no claim yet.
		 * u->handle is h; a wrapped fd under it is closed after it. */
		u->claimed_iface = -1;
		drop_handle(u);
		return -1;
	}
	return 0;
}

static int init_ctx(struct spd_usb *u, int no_scan, int fatal)
{
	libusb_context *ctx = NULL;
	int err;

	if (no_scan) {
#if defined(LIBUSB_API_VERSION) && LIBUSB_API_VERSION >= 0x0100010A
		struct libusb_init_option opt;
		/* Current libusb ignores this flag unless it is passed to
		 * libusb_init_context. set_option()+libusb_init() is unspecified. */
		opt.option = LIBUSB_OPTION_NO_DEVICE_DISCOVERY;
		opt.value.ival = 1;
		err = libusb_init_context(&ctx, &opt, 1);
#else
		libusb_set_option(NULL, LIBUSB_OPTION_NO_DEVICE_DISCOVERY);
		err = libusb_init(&ctx);
#endif
	} else {
		err = libusb_init(&ctx);
	}
	if (err < 0) {
		if (fatal)
			die_usb("libusb_init", err);
		return -1;
	}
	u->ctx = ctx;
	return 0;
}

static int is_digits_str(const char *s)
{
	if (!s || !s[0])
		return 0;
	for (; *s; s++) {
		if (*s < '0' || *s > '9')
			return 0;
	}
	return 1;
}

static const char *usbfs_root_dir(void)
{
	const char *r = getenv("SPDHOST_USBFS_ROOT");
	return (r && r[0]) ? r : "/dev/bus/usb";
}

static const char *sysfs_root_dir(void)
{
	const char *r = getenv("USB_SYSFS_ROOT");
	return (r && r[0]) ? r : "/sys/bus/usb/devices";
}

/* Read the 18-byte USB device descriptor directly from a /dev/bus/usb/BBB/DDD
 * node (Linux usbfs serves the cached device descriptor at offset 0 on read()). */
static int usbfs_read_desc(const char *path, uint16_t *vid, uint16_t *pid, uint16_t *bcd_usb)
{
	uint8_t desc[18];
	int fd = open(path, O_RDONLY | O_CLOEXEC);
	ssize_t r;

	if (fd < 0)
		return -1;
	r = read(fd, desc, sizeof(desc));
	close(fd);
	if (r < (ssize_t)sizeof(desc) || desc[0] < 18 || desc[1] != 0x01)
		return -1;
	*vid = (uint16_t)(desc[8] | ((uint16_t)desc[9] << 8));
	*pid = (uint16_t)(desc[10] | ((uint16_t)desc[11] << 8));
	if (bcd_usb)
		*bcd_usb = (uint16_t)(desc[2] | ((uint16_t)desc[3] << 8));
	return 0;
}

/* Direct /dev/bus/usb/BBB/DDD scan + open(O_RDWR) for rooted Android kernels
 * where libusb netlink/sysfs discovery fails or returns an empty list. */
static int usbfs_open_direct(unsigned want_vid, unsigned want_pid, int any_pid,
	unsigned *out_pid, char *out_path, size_t out_cap)
{
	const char *usbfs = usbfs_root_dir();
	DIR *root = opendir(usbfs);
	struct dirent *be;
	int found_fd = -1;

	if (!root)
		return -1;
	while ((be = readdir(root)) != NULL && found_fd < 0) {
		char busdir[512];
		DIR *bd;
		struct dirent *de;
		int blen;

		if (!is_digits_str(be->d_name))
			continue;
		blen = snprintf(busdir, sizeof(busdir), "%s/%s", usbfs, be->d_name);
		if (blen < 0 || (size_t)blen >= sizeof(busdir))
			continue;
		bd = opendir(busdir);
		if (!bd)
			continue;
		while ((de = readdir(bd)) != NULL) {
			char node[768];
			uint16_t v = 0, p = 0;
			int fd, nlen;

			if (!is_digits_str(de->d_name))
				continue;
			nlen = snprintf(node, sizeof(node), "%s/%s", busdir, de->d_name);
			if (nlen < 0 || (size_t)nlen >= sizeof(node))
				continue;
			if (usbfs_read_desc(node, &v, &p, NULL) != 0)
				continue;
			if (v != (want_vid & 0xffff))
				continue;
			if (!any_pid && p != (want_pid & 0xffff))
				continue;
			fd = open(node, O_RDWR | O_CLOEXEC);
			if (fd < 0)
				continue;
			if (out_pid)
				*out_pid = p;
			if (out_path && out_cap > 0) {
				size_t copy = strlen(node);
				if (copy >= out_cap)
					copy = out_cap - 1;
				memcpy(out_path, node, copy);
				out_path[copy] = '\0';
			}
			found_fd = fd;
			break;
		}
		closedir(bd);
	}
	closedir(root);
	return found_fd;
}

static int wrap_direct_fd(struct spd_usb *u, int direct_fd, libusb_device_handle **out_h)
{
	libusb_device_handle *h = NULL;
	int err;

	if (direct_fd < 0)
		return -1;
	if (direct_fd < 3) {
		int hi = fcntl(direct_fd, F_DUPFD_CLOEXEC, 3);
		close(direct_fd);
		if (hi < 0)
			return -1;
		direct_fd = hi;
	}
	if (!u->direct_usbfs) {
		if (u->ctx) {
			libusb_exit(u->ctx);
			u->ctx = NULL;
		}
		if (init_ctx(u, 1, 0) < 0) {
			close(direct_fd);
			return -1;
		}
		u->direct_usbfs = 1;
	}
	err = libusb_wrap_sys_device(u->ctx, (intptr_t)direct_fd, &h);
	if (err < 0 || !h) {
		close(direct_fd);
		return -1;
	}
	u->wrapped_fd = direct_fd;
	*out_h = h;
	return 0;
}

/* SPDHOST_USB_CAPS=1: ask usbfs what it supports (USBDEVFS_GET_CAPABILITIES,
 * the same ioctl libusb's linux backend runs when it opens a device) and say
 * which bulk path that puts libusb on. libusb splits a bulk transfer into
 * MAX_BULK_BUFFER_LENGTH (16384) URBs unless the kernel reports
 * BULK_SCATTER_GATHER or NO_PACKET_SIZE_LIM; split URBs carry
 * BULK_CONTINUATION only when the kernel has it. When the ioctl fails libusb
 * assumes BULK_CONTINUATION (linux_usbfs.c:1344). Diagnostic only: it sends
 * nothing to the device, changes no transfer, and prints only when the
 * variable is set. FD is the usbfs descriptor termux-usb handed over; the
 * vid:pid path has none to ask. */
static void usb_caps_probe(int fd)
{
	const char *env = getenv("SPDHOST_USB_CAPS");
	unsigned int caps = 0;
	int rc, e;

	if (!env || strcmp(env, "1"))
		return;
	if (fd < 0) {
		fprintf(stderr, "usbfs caps: no --usb-fd descriptor to ask (opened by vid:pid);"
			" libusb ran its own probe (on failure it assumes BULK_CONTINUATION,"
			" linux_usbfs.c:1344)\n");
		return;
	}
	rc = ioctl(fd, USBDEVFS_GET_CAPABILITIES, &caps);
	e = errno;
	if (rc < 0) {
		fprintf(stderr, "usbfs caps: USBDEVFS_GET_CAPABILITIES failed: errno %d (%s)\n", e,
			strerror(e));
		fprintf(stderr, "usbfs caps: libusb then assumes BULK_CONTINUATION only"
			" (linux_usbfs.c:1344): bulk is split into 16384-byte URBs, with continuation\n");
		return;
	}
	fprintf(stderr, "usbfs caps: 0x%08x%s%s%s%s%s%s%s\n", caps,
		(caps & USBDEVFS_CAP_ZERO_PACKET) ? " ZERO_PACKET" : "",
		(caps & USBDEVFS_CAP_BULK_CONTINUATION) ? " BULK_CONTINUATION" : "",
		(caps & USBDEVFS_CAP_NO_PACKET_SIZE_LIM) ? " NO_PACKET_SIZE_LIM" : "",
		(caps & USBDEVFS_CAP_BULK_SCATTER_GATHER) ? " BULK_SCATTER_GATHER" : "",
		(caps & USBDEVFS_CAP_REAP_AFTER_DISCONNECT) ? " REAP_AFTER_DISCONNECT" : "",
		(caps & USBDEVFS_CAP_MMAP) ? " MMAP" : "",
		(caps & USBDEVFS_CAP_DROP_PRIVILEGES) ? " DROP_PRIVILEGES" : "");
	if (caps & (USBDEVFS_CAP_BULK_SCATTER_GATHER | USBDEVFS_CAP_NO_PACKET_SIZE_LIM))
		fprintf(stderr, "usbfs caps: libusb bulk path: a single URB per transfer (%s)\n",
			(caps & USBDEVFS_CAP_BULK_SCATTER_GATHER) ? "scatter-gather" : "no packet size limit");
	else if (caps & USBDEVFS_CAP_BULK_CONTINUATION)
		fprintf(stderr, "usbfs caps: libusb bulk path: split into 16384-byte URBs, with"
			" BULK_CONTINUATION\n");
	else
		fprintf(stderr, "usbfs caps: libusb bulk path: split into 16384-byte URBs, WITHOUT"
			" continuation\n");
}

int spd_usb_open_wait(struct spd_usb *u, int fd, unsigned vid, unsigned pid,
	int timeout_ms, int wait_sec)
{
	libusb_device_handle *h = NULL;
	int err;

	memset(u, 0, sizeof(*u));
	u->timeout_ms = timeout_ms;
	u->vid = vid;
	u->pid = pid;
	u->reac_left = 4;
	u->claimed_iface = -1;
	u->wrapped_fd = -1;
	u->fd_mode = fd >= 0;
	u->last_bus[0] = 0;
	{
		const char *bus = getenv("SPDHOST_USB_BUS");
		if (bus && bus[0] && strncmp(bus, "/dev/bus/usb/", 13) == 0)
			snprintf(u->last_bus, sizeof(u->last_bus), "%s", bus);
	}
	if (u->fd_mode) {
		init_ctx(u, 1, 1);
	} else if (init_ctx(u, 0, 0) < 0) {
		/* Android 11-15 / KernelSU / APatch fallback: libusb netlink/udev
		 * discovery can fail; use NO_DEVICE_DISCOVERY + direct /dev/bus/usb. */
		init_ctx(u, 1, 1);
		u->direct_usbfs = 1;
	}

	if (fd >= 0) {
		if (fcntl(fd, F_GETFD) == -1) {
			fprintf(stderr, "USB FD %d is not open: %s\n", fd, strerror(errno));
			exit(1);
		}
		err = libusb_wrap_sys_device(u->ctx, (intptr_t)fd, &h);
		if (err < 0) {
			fprintf(stderr,
				"libusb_wrap_sys_device(%d): %s\n"
				"The descriptor must be a live usbfs FD from termux-usb.\n",
				fd, libusb_error_name(err));
			exit(1);
		}
		u->wrapped_fd = fd;
	} else {
		long long deadline = wait_sec > 0 ? spd_mono_ms() + (long long)wait_sec * 1000LL : 0;
		int logged = 0;
		for (;;) {
			if (!u->direct_usbfs)
				h = libusb_open_device_with_vid_pid(u->ctx, (uint16_t)vid, (uint16_t)pid);
			if (!h) {
				int dfd = usbfs_open_direct(vid, pid, 0, NULL,
					u->last_bus, sizeof(u->last_bus));
				if (dfd >= 0) {
					if (wrap_direct_fd(u, dfd, &h) != 0)
						h = NULL;
				}
			}
			if (h)
				break;
			if (spd_interrupted) {
				fprintf(stderr, "interrupted while waiting for USB device %04x:%04x\n", vid, pid);
				exit(1);
			}
			if (wait_sec <= 0 || spd_mono_ms() >= deadline) {
				fprintf(stderr, "no USB device %04x:%04x (permission or cable)\n", vid, pid);
				exit(1);
			}
			if (!logged) {
				fprintf(stderr, "waiting for USB device %04x:%04x (up to %ds)...\n",
					vid, pid, wait_sec);
				logged = 1;
			}
			usleep(50000);
		}
	}
	usb_caps_probe(u->wrapped_fd >= 0 ? u->wrapped_fd : fd);
	if (adopt(u, h, fd < 0))
		exit(1);
	g_live_usb = u;
	{
		static int atexit_added;
		if (!atexit_added) {
			atexit(atexit_release);
			atexit_added = 1;
		}
	}
	return 0;
}

int spd_usb_open(struct spd_usb *u, int fd, unsigned vid, unsigned pid, int timeout_ms)
{
	return spd_usb_open_wait(u, fd, vid, pid, timeout_ms, 0);
}

void spd_usb_enable_reacquire(struct spd_usb *u, const char *self_path)
{
	if (!u)
		return;
	u->reacquire = 1;
	if (self_path)
		snprintf(u->self_path, sizeof(u->self_path), "%s", self_path);
}

void spd_usb_close(struct spd_usb *u)
{
	if (!u)
		return;
	release_claimed(u);
	if (g_live_usb == u)
		g_live_usb = NULL;
	drop_handle(u);
	if (u->sock_mode) {
		close(u->sock_fd);
		u->sock_mode = 0;
		u->sock_fd = -1;
	}
	if (u->ctx)
		libusb_exit(u->ctx);
	u->handle = NULL;
	u->ctx = NULL;
}

int spd_usb_line_state(struct spd_usb *u)
{
	int err = libusb_control_transfer(u->handle, 0x21, 34, 0x601, 0, NULL, 0, u->timeout_ms);
	if (err < 0) {
		fprintf(stderr, "line-state control transfer failed: %s\n", libusb_error_name(err));
		fprintf(stderr, "retry with --no-line-state if this device is not a phone BootROM\n");
		return -1;
	}
	if (brom_trace_on())
		fprintf(stderr, "brom: line-state done @%lldms\n", spd_mono_ms());
	return 0;
}

int spd_usb_bulk_send(struct spd_usb *u, const uint8_t *buf, int len)
{
	int sent = 0;
	int err = libusb_bulk_transfer(u->handle, u->ep_out,
		(unsigned char *)buf, len, &sent, u->timeout_ms);
	if (err < 0) {
		fprintf(stderr, "usb send: %s\n", libusb_error_name(err));
		/* NO_DEVICE/PIPE/IO after EXEC usually means the device left the bus.
		 * Mark gone so reopen_if_gone can reacquire; return -1 for all three.
		 * C9 (audit6): B2-7.1 stopped marking PIPE gone for EVERY caller,
		 * which turned the hello/exec/final-chunk reacquire into a hard
		 * failure. The old handling is back; `stalled` records that it was
		 * a PIPE, and only end_session reads it (a stall there is not a
		 * reset leaving the bus). */
		if (err == LIBUSB_ERROR_NO_DEVICE || err == LIBUSB_ERROR_IO || err == LIBUSB_ERROR_PIPE) {
			u->gone = 1;
			u->stalled = err == LIBUSB_ERROR_PIPE;
			return -1;
		}
		/* TIMEOUT (and other non-disconnect errors): -2, gone unset.
		 * BootROM hello may soft-retry TIMEOUT; other callers treat <0 as fail. */
		return -2;
	}
	if (sent != len) {
		fprintf(stderr, "usb send short: %d/%d\n", sent, len);
		return -2;
	}
	/* Send a zero-length packet for both Full-Speed (64B) and High-Speed (512B)
	 * bulk pipes when the transfer is an exact multiple of out_mps.
	 * SPDHOST_NO_SEND_ZLP=1 turns it off. */
	if (!extra_off("SPDHOST_NO_SEND_ZLP") &&
		(u->out_mps == 64 || u->out_mps == 512) &&
		len > 0 && (len % u->out_mps) == 0) {
		int dummy = 0;
		int zerr = libusb_bulk_transfer(u->handle, u->ep_out, NULL, 0, &dummy, u->timeout_ms);
		if (zerr < 0) {
			fprintf(stderr, "usb send zlp: %s\n", libusb_error_name(zerr));
			if (zerr == LIBUSB_ERROR_NO_DEVICE || zerr == LIBUSB_ERROR_IO || zerr == LIBUSB_ERROR_PIPE) {
				u->gone = 1;
				u->stalled = zerr == LIBUSB_ERROR_PIPE;
				return -1;
			}
			return -2;
		}
	}
	return sent;
}

int spd_usb_bulk_recv(struct spd_usb *u, uint8_t *buf, int cap, int timeout_ms)
{
	int got = 0;
	int err = libusb_bulk_transfer(u->handle, u->ep_in, buf, cap, &got, timeout_ms);
	if (err == LIBUSB_ERROR_TIMEOUT) {
		/* EXPERIMENT (item 2): libusb may report TIMEOUT together with bytes
		 * that arrived before the cancel. Keep them instead of dropping. */
		if (got > 0) {
			if (brom_trace_on())
				fprintf(stderr, "brom: recv TIMEOUT but %d bytes arrived; keeping\n", got);
			return got;
		}
		return 0;
	}
	if (err == LIBUSB_ERROR_NO_DEVICE || err == LIBUSB_ERROR_IO || err == LIBUSB_ERROR_PIPE) {
		/* C9: same as before B2-7.1 (gone for all three, so the hello/exec
		 * paths can reacquire); `stalled` lets end_session tell a PIPE apart. */
		u->gone = 1;
		u->stalled = err == LIBUSB_ERROR_PIPE;
		fprintf(stderr, "usb recv: %s (%s)\n", libusb_error_name(err),
			u->stalled ? "stall" : "device left the bus");
		return -1;
	}
	if (err < 0) {
		fprintf(stderr, "usb recv: %s\n", libusb_error_name(err));
		return -2;
	}
	return got;
}

static int send_fd(int sock, int fd)
{
	struct msghdr msg;
	struct iovec iov;
	char buf[1] = { 'F' };
	union {
		char buf[CMSG_SPACE(sizeof(int))];
		struct cmsghdr align;
	} cbuf;
	struct cmsghdr *cmsg;

	memset(&msg, 0, sizeof(msg));
	memset(&cbuf, 0, sizeof(cbuf));
	iov.iov_base = buf;
	iov.iov_len = 1;
	msg.msg_iov = &iov;
	msg.msg_iovlen = 1;
	msg.msg_control = cbuf.buf;
	msg.msg_controllen = sizeof(cbuf.buf);
	cmsg = CMSG_FIRSTHDR(&msg);
	cmsg->cmsg_level = SOL_SOCKET;
	cmsg->cmsg_type = SCM_RIGHTS;
	cmsg->cmsg_len = CMSG_LEN(sizeof(int));
	memcpy(CMSG_DATA(cmsg), &fd, sizeof(fd));
	if (sendmsg(sock, &msg, 0) < 0) {
		perror("sendmsg");
		return -1;
	}
	return 0;
}

static int recv_fd(int sock)
{
	struct msghdr msg;
	struct iovec iov;
	char buf[1];
	union {
		char buf[CMSG_SPACE(sizeof(int) * 4)];
		struct cmsghdr align;
	} cbuf;
	struct cmsghdr *cmsg;
	ssize_t r;
	int fd = -1;

	memset(&msg, 0, sizeof(msg));
	memset(&cbuf, 0, sizeof(cbuf));
	iov.iov_base = buf;
	iov.iov_len = 1;
	msg.msg_iov = &iov;
	msg.msg_iovlen = 1;
	msg.msg_control = cbuf.buf;
	msg.msg_controllen = sizeof(cbuf.buf);
	r = recvmsg(sock, &msg, MSG_CMSG_CLOEXEC);
	if (r <= 0) {
		if (r < 0)
			perror("recvmsg");
		return -1;
	}
	for (cmsg = CMSG_FIRSTHDR(&msg); cmsg; cmsg = CMSG_NXTHDR(&msg, cmsg)) {
		if (cmsg->cmsg_level == SOL_SOCKET && cmsg->cmsg_type == SCM_RIGHTS
			&& cmsg->cmsg_len >= CMSG_LEN(sizeof(int))) {
			size_t nbytes = cmsg->cmsg_len - CMSG_LEN(0);
			size_t nfds = nbytes / sizeof(int), k;
			for (k = 0; k < nfds; k++) {
				int one = -1;
				memcpy(&one, CMSG_DATA(cmsg) + k * sizeof(int), sizeof(int));
				if (fd < 0 && !(msg.msg_flags & MSG_CTRUNC))
					fd = one;
				else if (one >= 0)
					close(one);
			}
		}
	}
	if (msg.msg_flags & MSG_CTRUNC) {
		if (fd >= 0)
			close(fd);
		return -1;
	}
	return fd;
}

int spd_usb_emit_fd(const char *sock_path, const char *argv_fd)
{
	struct sockaddr_un addr;
	const char *env;
	char *end = NULL;
	long fd;
	int sock;

	env = getenv("TERMUX_USB_FD");      /* SPD_USB_FD aliases TERMUX_USB_FD */
	if (!env || !env[0]) {
		env = getenv("SPD_USB_FD");
		if (env && !env[0])
			env = NULL;
	}
	/* termux-usb only sets TERMUX_USB_FD when it was given -E. Without it the
	 * descriptor is the launcher's argv[1] — the same two-form contract the
	 * wrapper's generated launcher already honours (${TERMUX_USB_FD:-${1:-}}).
	 * Reading only the env var here would make reopen fail outright on an
	 * older termux-api. */
	if ((!env || !env[0]) && argv_fd && argv_fd[0])
		env = argv_fd;
	if (!env || !env[0]) {
		fprintf(stderr, "SPDHOST_EMIT_SOCK set but no USB fd (TERMUX_USB_FD/SPD_USB_FD unset, no argv[1])\n");
		return 1;
	}
	errno = 0;
	fd = strtol(env, &end, 10);
	if (end == env || *end || errno || fd < 3 || fd > 0x7fffffff) {
		fprintf(stderr, "bad TERMUX_USB_FD/SPD_USB_FD: %s (need open FD >= 3)\n", env);
		return 1;
	}
	if (fcntl((int)fd, F_GETFD) == -1) {
		fprintf(stderr, "TERMUX_USB_FD/SPD_USB_FD %ld is not open: %s\n", fd, strerror(errno));
		return 1;
	}
	if (strlen(sock_path) >= sizeof(addr.sun_path)) {
		fprintf(stderr, "fd socket path too long: %s\n", sock_path);
		return 1;
	}
	sock = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
	if (sock < 0) {
		perror("socket");
		return 1;
	}
	memset(&addr, 0, sizeof(addr));
	addr.sun_family = AF_UNIX;
	memcpy(addr.sun_path, sock_path, strlen(sock_path) + 1);
	if (connect(sock, (struct sockaddr *)&addr, sizeof(addr)) < 0) {
		perror("connect fd socket");
		close(sock);
		return 1;
	}
	if (send_fd(sock, (int)fd)) {
		close(sock);
		return 1;
	}
	close(sock);
	return 0;
}

/* ---- P0-5: --usb-fd-sock (README "USB fd socket") ------------------------
 * The app (Android: a LocalServerSocket on a filesystem path in its private
 * dir) holds the UsbDeviceConnection and passes its fd to spdhost:
 *   spdhost -> app   "HELLO 1\n"
 *   app -> spdhost   one byte 'F' carrying the usbfs fd (SCM_RIGHTS)
 *                    (any reply without an fd, or EOF = refused)
 * and later, when a transfer finds the device gone:
 *   spdhost -> app   "REACQ vid=1782\n"
 *   app -> spdhost   one byte 'F' carrying the new usbfs fd (SCM_RIGHTS), or
 *                    one byte 'N' / EOF = refused (no reopen)
 * Before anything is sent the server must be this uid (SO_PEERCRED). */
#define SOCK_HELLO_MS 10000
#define SOCK_REACQ_MS 15000

static int sock_send_line(int sock, const char *line)
{
	size_t len = strlen(line), off = 0;
	while (off < len) {
		ssize_t n = send(sock, line + off, len - off, MSG_NOSIGNAL);
		if (n < 0 && errno == EINTR)
			continue;
		if (n <= 0)
			return -1;
		off += (size_t)n;
	}
	return 0;
}

/* 1 readable, 0 timed out, -1 error. Interrupt-aware like the other loops. */
static int sock_wait(int sock, int ms)
{
	struct pollfd p;
	long long end = spd_mono_ms() + ms;
	for (;;) {
		long long left = end - spd_mono_ms();
		int r;
		if (spd_interrupted)
			return -1;
		if (left <= 0)
			return 0;
		p.fd = sock;
		p.events = POLLIN;
		p.revents = 0;
		r = poll(&p, 1, left > 250 ? 250 : (int)left);
		if (r > 0)
			return 1;
		if (r < 0 && errno != EINTR)
			return -1;
	}
}

int spd_usb_sock_get_fd(const char *path, int *sock_out)
{
	struct sockaddr_un addr;
	struct ucred cr;
	socklen_t crlen = sizeof(cr);
	int sock, fd, r;
	uid_t me;

	*sock_out = -1;
	if (!path || !path[0]) {
		fprintf(stderr, "--usb-fd-sock: empty path\n");
		return -1;
	}
	if (strlen(path) >= sizeof(addr.sun_path)) {
		fprintf(stderr, "--usb-fd-sock: path is %zu bytes; a unix socket path must be < %zu\n",
			strlen(path), sizeof(addr.sun_path));
		return -1;
	}
	sock = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
	if (sock < 0) {
		perror("--usb-fd-sock: socket");
		return -1;
	}
	memset(&addr, 0, sizeof(addr));
	addr.sun_family = AF_UNIX;
	memcpy(addr.sun_path, path, strlen(path) + 1);
	if (connect(sock, (struct sockaddr *)&addr, sizeof(addr)) < 0) {
		fprintf(stderr, "--usb-fd-sock: connect %s: %s\n", path, strerror(errno));
		close(sock);
		return -1;
	}
	/* Who is listening: only our own uid may hand us a device (P0-5 §8a). */
	if (getsockopt(sock, SOL_SOCKET, SO_PEERCRED, &cr, &crlen) < 0 || crlen < sizeof(cr)) {
		fprintf(stderr, "--usb-fd-sock: refused: cannot read the server's credentials (SO_PEERCRED): %s\n",
			strerror(errno));
		close(sock);
		return -1;
	}
	me = getuid();
	if (cr.uid != me) {
		fprintf(stderr, "--usb-fd-sock: refused: socket server uid %u is not this process's uid %u\n",
			(unsigned)cr.uid, (unsigned)me);
		close(sock);
		return -1;
	}
	if (sock_send_line(sock, "HELLO 1\n")) {
		fprintf(stderr, "--usb-fd-sock: HELLO send failed: %s\n", strerror(errno));
		close(sock);
		return -1;
	}
	r = sock_wait(sock, SOCK_HELLO_MS);
	if (r <= 0) {
		fprintf(stderr, "--usb-fd-sock: %s\n",
			r == 0 ? "no descriptor from the server within 10 s" : "interrupted or poll failed");
		close(sock);
		return -1;
	}
	fd = recv_fd(sock);
	if (fd < 0) {
		fprintf(stderr, "--usb-fd-sock: the server sent no descriptor (refused or closed)\n");
		close(sock);
		return -1;
	}
	/* Keep fds 0..2 free for stdio, and do not leak the device into children. */
	if (fd < 3) {
		int hi = fcntl(fd, F_DUPFD_CLOEXEC, 3);
		close(fd);
		if (hi < 0) {
			perror("--usb-fd-sock: dup");
			close(sock);
			return -1;
		}
		fd = hi;
	} else {
		int fl = fcntl(fd, F_GETFD);
		if (fl >= 0)
			fcntl(fd, F_SETFD, fl | FD_CLOEXEC);
	}
	*sock_out = sock;
	return fd;
}

void spd_usb_attach_sock(struct spd_usb *u, int sock)
{
	if (!u || sock < 0)
		return;
	u->sock_mode = 1;
	u->sock_fd = sock;
}

/* REACQ over the socket: ask the app for a fresh usbfs descriptor after the
 * phone re-enumerates (e.g. post-FDL EXEC). Wait up to SOCK_REACQ_MS (15 s)
 * for Android UsbManager re-enumeration + permission prompt. On 'F' +
 * SCM_RIGHTS: normalize fd >= 3 with FD_CLOEXEC, wrap via libusb, and adopt
 * with strict_pid=0 (PID may change under vid == 1782). On 'N', EOF, or
 * timeout: log cleanly and return -1. */
static int grab_sock(struct spd_usb *u)
{
	char req[32];
	libusb_device_handle *h = NULL;
	int r, got, err;

	if (u->sock_fd < 0) {
		fprintf(stderr, "fd socket: closed; not reopening\n");
		return -1;
	}
	snprintf(req, sizeof(req), "REACQ vid=%04x\n", u->vid & 0xffff);
	if (sock_send_line(u->sock_fd, req)) {
		fprintf(stderr, "fd socket: REACQ send failed (%s); not reopening\n", strerror(errno));
		return -1;
	}
	r = sock_wait(u->sock_fd, SOCK_REACQ_MS);
	if (r <= 0) {
		fprintf(stderr, "fd socket: %s; not reopening\n",
			r == 0 ? "no REACQ answer within 15 s" : "interrupted while waiting for the REACQ answer");
		return -1;
	}
	got = recv_fd(u->sock_fd);
	if (got < 0) {
		fprintf(stderr, "fd socket: the app answered no to REACQ; not reopening\n");
		return -1;
	}
	/* Keep fds 0..2 free for stdio, and do not leak the device into children. */
	if (got < 3) {
		int hi = fcntl(got, F_DUPFD_CLOEXEC, 3);
		close(got);
		if (hi < 0) {
			perror("fd socket: dup");
			return -1;
		}
		got = hi;
	} else {
		int fl = fcntl(got, F_GETFD);
		if (fl >= 0)
			fcntl(got, F_SETFD, fl | FD_CLOEXEC);
	}
	err = libusb_wrap_sys_device(u->ctx, (intptr_t)got, &h);
	if (err < 0 || !h) {
		fprintf(stderr, "fd socket: reopen wrap FD %d: %s\n",
			got, err < 0 ? libusb_error_name(err) : "null handle");
		close(got);
		return -1;
	}
	/* libusb does not own got: u->wrapped_fd does from here, and
	 * drop_handle() closes it after libusb_close(), in adopt() on
	 * failure or at the next reacquire / spd_usb_close(). */
	u->wrapped_fd = got;
	/* After a loader reset the product id can change. Vendor stays 1782. */
	if (adopt(u, h, 0))
		return -1;
	fprintf(stderr, "fd socket: reopened via fd socket\n");
	return 0;
}

int spd_usb_sock_open(struct spd_usb *u, int fd, int sock_fd,
	unsigned vid, unsigned pid, int timeout_ms)
{
	libusb_device_handle *h = NULL;
	int err, ok = 0;

	memset(u, 0, sizeof(*u));
	u->timeout_ms = timeout_ms;
	u->vid = vid;
	u->pid = pid;
	u->reac_left = 4;
	u->claimed_iface = -1;
	u->wrapped_fd = -1;
	u->fd_mode = 1;
	u->sock_mode = sock_fd >= 0 ? 1 : 0;
	u->sock_fd = sock_fd;
	u->reacquire = 1;
	{
		const char *bus = getenv("SPDHOST_USB_BUS");
		if (bus && bus[0] && strncmp(bus, "/dev/bus/usb/", 13) == 0)
			snprintf(u->last_bus, sizeof(u->last_bus), "%s", bus);
	}
	init_ctx(u, 1, 1);

	if (fd < 0 || fcntl(fd, F_GETFD) == -1) {
		fprintf(stderr, "USB FD %d is not open: %s\n", fd, strerror(errno));
		spd_usb_close(u);
		return -1;
	}
	err = libusb_wrap_sys_device(u->ctx, (intptr_t)fd, &h);
	if (err < 0 || !h) {
		fprintf(stderr, "libusb_wrap_sys_device(%d): %s\n",
			fd, err < 0 ? libusb_error_name(err) : "null handle");
		close(fd);
		if (grab_sock(u) != 0) {
			fprintf(stderr, "initial USB descriptor failed; unplug, re-enter BROM, and retry\n");
			spd_usb_close(u);
			return -1;
		}
		ok = 1;
	} else {
		u->wrapped_fd = fd;
		usb_caps_probe(fd);
		if (adopt(u, h, 0) == 0) {
			ok = 1;
		} else if (grab_sock(u) == 0) {
			ok = 1;
		} else {
			fprintf(stderr, "initial USB descriptor failed; unplug, re-enter BROM, and retry\n");
			spd_usb_close(u);
			return -1;
		}
	}
	if (!ok) {
		spd_usb_close(u);
		return -1;
	}
	g_live_usb = u;
	{
		static int atexit_added;
		if (!atexit_added) {
			atexit(atexit_release);
			atexit_added = 1;
		}
	}
	return 0;
}

/* Whole stdout, capped at 64 KiB. A 256-byte fgets splits one JSON line
 * and glues or drops paths. Caller frees. NULL if popen or malloc fails. */
static char *read_cmd(const char *cmd)
{
	FILE *p;
	char *buf, *grown;
	size_t n = 0, bcap = 4096, got;

	p = popen(cmd, "r");
	if (!p)
		return NULL;
	buf = malloc(bcap);
	if (!buf) {
		pclose(p);
		return NULL;
	}
	while (n + 1 < bcap) {
		got = fread(buf + n, 1, bcap - n - 1, p);
		if (!got)
			break;
		n += got;
		if (n + 1 >= bcap && bcap < 65536) {
			grown = realloc(buf, bcap * 2);
			if (!grown)
				break;
			buf = grown;
			bcap *= 2;
		}
	}
	buf[n] = 0;
	pclose(p);
	return buf;
}

/* Fill out with one usable bus path. The remembered path wins when it is
 * still listed. Otherwise one vendor-1782 node wins over mice and hubs.
 * A lone path with no vendor id is still taken. A list longer than the
 * stored prefix is not guessed, except for that remembered path.
 * Returns -1 on a list failure, 1 when out is set, or the device count
 * when nothing is chosen. */
static int list_one_device(char *out, size_t cap, const char *prefer)
{
	char *buf;
	struct spd_usb_dev devs[16];
	int count, stored, t = 8;
	const char *e;
	char cmd[192];

	out[0] = 0;
	e = getenv("SPD_USB_LIST_TIMEOUT");
	if (e && e[0]) {
		t = atoi(e);
		if (t < 1)
			t = 8;
		if (t > 60)
			t = 60;
	}
	/* Same bound as the wrapper. Without `timeout`, fall back to a plain
	 * list so a host that has no coreutils still reacquires. */
	snprintf(cmd, sizeof(cmd),
		"if command -v timeout >/dev/null 2>&1; then "
		"timeout %d termux-usb -l 2>/dev/null; "
		"else termux-usb -l 2>/dev/null; fi", t);
	buf = read_cmd(cmd);
	if (!buf)
		return -1;
	count = spd_usb_collect_devs(buf, devs, 16, 0);
	free(buf);
	stored = count < 16 ? count : 16;
	if (count <= 16)
		spd_usb_fill_sysfs(devs, stored);
	if (spd_usb_choose_bounded(devs, stored, count, prefer, out, cap)) {
		if (count > 1)
			fprintf(stderr, "reacquire: using %s (%d USB devices listed)\n",
				out, count);
		return 1;
	}
	return count;
}

static void print_bus_paths(void)
{
	char *buf;
	struct spd_usb_dev devs[16];
	int count, shown, i;

	buf = read_cmd("termux-usb -l 2>/dev/null");
	if (!buf) {
		fprintf(stderr, "  (none)\n");
		return;
	}
	count = spd_usb_collect_devs(buf, devs, 16, 0);
	free(buf);
	if (count <= 0) {
		fprintf(stderr, "  (none)\n");
		return;
	}
	shown = count < 16 ? count : 16;
	for (i = 0; i < shown; i++)
		fprintf(stderr, "  %s\n", devs[i].path);
	if (count > 16)
		fprintf(stderr, "  ... and %d more\n", count - 16);
}

/* Does the installed termux-usb understand -E (export TERMUX_USB_FD)?
 * The wrapper probes the same way and keeps a legacy fallback, and the reopen
 * child below used to hardcode -E anyway — so on a termux-api that predates
 * the flag, every reopen attempt failed and the tool could never pick the
 * device up again after a loader reset: the handle stays dead and every
 * subsequent transfer times out. Probe, and drop -E when it is not there. */
static int termux_usb_has_e(void)
{
	FILE *p = popen("termux-usb -h 2>&1", "r");
	char buf[4096];
	size_t n = 0;
	const char *q;

	if (!p)
		return 0;
	n = fread(buf, 1, sizeof(buf) - 1, p);
	buf[n] = 0;
	pclose(p);
	for (q = buf; (q = strstr(q, "-E")) != NULL; q += 2) {
		int pre_ok = (q == buf || q[-1] == ' ' || q[-1] == '\t' || q[-1] == '\n' || q[-1] == '[');
		int post_ok = (q[2] == '\0' || q[2] == ' ' || q[2] == '\t' || q[2] == '\n' ||
			q[2] == '\r' || q[2] == ']' || q[2] == ',' || q[2] == '|');
		if (pre_ok && post_ok)
			return 1;
	}
	return 0;
}

/* P4 post-FDL reconnect SM (deferred — stub/docs only this release):
 * intended harden on gone/post-EXEC: close → wait unique 1782 (prefer 4d00)
 * → re-termux-usb → new wrap; refuse multi-device auto-pick; never mid-hello.
 * This helper is the existing Termux reopen path; do not rewrite mid-BootROM. */
static int grab_termux(struct spd_usb *u)
{
	char dir[192];
	char sock_path[224];
	char dev[128];
	struct sockaddr_un addr;
	int listen_fd = -1, conn = -1, got = -1, i;
	int has_e;
	const char *tmp;

	if (!u->self_path[0]) {
		fprintf(stderr, "cannot reacquire: missing path to this binary\n");
		return -1;
	}
	tmp = getenv("TMPDIR");
	if (!tmp || !tmp[0])
		tmp = "/tmp";
	if ((size_t)snprintf(dir, sizeof(dir), "%s/spdhost-XXXXXX", tmp) >= sizeof(dir)) {
		fprintf(stderr, "TMPDIR is too long for a socket path\n");
		return -1;
	}
	if (!mkdtemp(dir)) {
		perror("mkdtemp");
		return -1;
	}
	if ((size_t)snprintf(sock_path, sizeof(sock_path), "%s/fd.sock", dir) >= sizeof(sock_path)
		|| strlen(sock_path) >= sizeof(((struct sockaddr_un *)0)->sun_path)) {
		fprintf(stderr, "socket path too long\n");
		rmdir(dir);
		return -1;
	}
	/* Once, before the retry loop: this spawns a helper, and the loop runs up
	 * to 60 times inside a window the BootROM measures in seconds. */
	has_e = termux_usb_has_e();
	listen_fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
	if (listen_fd < 0) {
		perror("socket");
		rmdir(dir);
		return -1;
	}
	memset(&addr, 0, sizeof(addr));
	addr.sun_family = AF_UNIX;
	memcpy(addr.sun_path, sock_path, strlen(sock_path) + 1);
	if (bind(listen_fd, (struct sockaddr *)&addr, sizeof(addr)) < 0 || listen(listen_fd, 1) < 0) {
		perror("bind fd socket");
		close(listen_fd);
		rmdir(dir);
		return -1;
	}

	for (i = 0; i < 60 && got < 0; i++) {
		int n;
		pid_t pid;
		struct pollfd pfd;
		int status;

		if (spd_interrupted) {
			fprintf(stderr, "interrupted; giving up on reacquire\n");
			break;
		}
		n = list_one_device(dev, sizeof(dev), u->last_bus);
		if (n < 0) {
			fprintf(stderr, "termux-usb -l failed. Is Termux:API installed?\n");
			break;
		}
		if (n != 1 || !dev[0]) {
			if (n > 1) {
				/* Prefer last_bus when several nodes exist; otherwise keep
				 * waiting through the renumeration window, then explain. */
				if (u->last_bus[0] && i > 0 && i % 12 == 0) {
					fprintf(stderr, "reacquire: %d USB devices; remembered %s is gone\n",
						n, u->last_bus);
					fprintf(stderr, "pass an explicit /dev/bus/usb/... to spdhost-usb:\n");
					print_bus_paths();
				} else if (!u->last_bus[0] && (i == 0 || i % 12 == 0)) {
					fprintf(stderr, "reacquire: %d USB devices; waiting for a single node\n", n);
					print_bus_paths();
				}
			} else if (i == 0) {
				fprintf(stderr, "waiting for the phone to reappear on USB\n");
			}
			usleep(250000);
			continue;
		}
		pid = fork();
		if (pid < 0) {
			perror("fork");
			break;
		}
		if (pid == 0) {
			const char *av[8];
			int k = 0;
			setenv("SPDHOST_EMIT_SOCK", sock_path, 1);
			av[k++] = "termux-usb";
			av[k++] = "-r";
			if (has_e)
				av[k++] = "-E";
			av[k++] = "-e";
			av[k++] = u->self_path;
			av[k++] = dev;
			av[k] = NULL;
			execvp("termux-usb", (char *const *)av);
			perror("termux-usb");
			_exit(127);
		}
		{
			long long end_ms = spd_mono_ms() + 8000;
			int ready = 0;
			while (!spd_interrupted) {
				long long left = end_ms - spd_mono_ms();
				int pr;
				if (left <= 0)
					break;
				pfd.fd = listen_fd;
				pfd.events = POLLIN;
				pfd.revents = 0;
				pr = poll(&pfd, 1, left > 250 ? 250 : (int)left);
				if (pr > 0) {
					ready = 1;
					break;
				}
				if (pr < 0 && errno != EINTR)
					break;
			}
			if (ready)
				conn = accept(listen_fd, NULL, NULL);
		}
		if (conn >= 0)
			got = recv_fd(conn);
		if (conn >= 0)
			close(conn);
		conn = -1;
		if (got >= 0 && got < 3) {
			int moved = fcntl(got, F_DUPFD_CLOEXEC, 3);
			close(got);
			got = moved;
		}
		/* Reap termux-usb without hanging forever if the prompt timed out. */
		{
			int waited = 0, killed = 0;
			for (;;) {
				pid_t w = waitpid(pid, &status, WNOHANG);
				if (w == pid || (w < 0 && errno != EINTR))
					break;
				if (got < 0 && !killed) {
					kill(pid, SIGTERM);
					killed = 1;
				}
				if (waited >= 20) {
					kill(pid, SIGKILL);
					while (waitpid(pid, &status, 0) < 0 && errno == EINTR)
						;
					break;
				}
				usleep(50000);
				waited++;
			}
		}
		if (got < 0) {
			usleep(250000);
			continue;
		}
		{
			libusb_device_handle *h = NULL;
			int err = libusb_wrap_sys_device(u->ctx, (intptr_t)got, &h);
			if (err < 0) {
				fprintf(stderr,
					"reopen wrap FD %d: %s (need a live usbfs FD from termux-usb)\n",
					got, libusb_error_name(err));
				close(got);
				got = -1;
				continue;
			}
			/* libusb does not own got: u->wrapped_fd does from here, and
			 * drop_handle() closes it after libusb_close(), in adopt() on
			 * failure or at the next reacquire / spd_usb_close(). */
			u->wrapped_fd = got;
			got = -1;
			/* After a loader reset the product id can change. Vendor stays 1782. */
			if (adopt(u, h, 0)) {
				usleep(250000);
				continue;
			}
			snprintf(u->last_bus, sizeof(u->last_bus), "%s", dev);
			fprintf(stderr, "reopened %s\n", dev);
			break;
		}
	}

	close(listen_fd);
	unlink(sock_path);
	rmdir(dir);
	return u->handle ? 0 : -1;
}

/* After a loader starts the product id may change; vendor stays 1782.
 * Enumerate that vendor. On a desktop several 1782 devices can be attached
 * at once (another phone, a hub full of unrelated gear that happens to
 * share the vendor ID). To avoid silently reattaching to the wrong one,
 * prefer a device whose product id still matches what we had before this
 * reset; only fall back to "first one that opens" when nothing matches,
 * and say so, since that fallback is a guess. */
static int grab_enum(struct spd_usb *u)
{
	int i;
	for (i = 0; i < 60; i++) {
		libusb_device **list = NULL;
		ssize_t n, k;
		unsigned vendor_matches = 0;
		if (spd_interrupted) {
			fprintf(stderr, "interrupted; giving up on reacquire\n");
			break;
		}
		if (i == 0)
			fprintf(stderr, "waiting for vendor %04x to reappear (any product)\n", u->vid);
		if (!u->direct_usbfs)
			n = libusb_get_device_list(u->ctx, &list);
		else
			n = -1;
		if (n > 0 && list) {
			for (k = 0; k < n; k++) {
				struct libusb_device_descriptor d;
				if (libusb_get_device_descriptor(list[k], &d) == 0 && d.idVendor == u->vid)
					vendor_matches++;
			}
			/* Pass 1: exact match on the product id we had before the reset. */
			for (k = 0; k < n; k++) {
				struct libusb_device_descriptor d;
				libusb_device_handle *h = NULL;
				if (libusb_get_device_descriptor(list[k], &d) < 0)
					continue;
				if (d.idVendor != u->vid || d.idProduct != u->pid)
					continue;
				if (libusb_open(list[k], &h) < 0 || !h)
					continue;
				if (adopt(u, h, 1) == 0) {
					fprintf(stderr, "reopened %04x:%04x\n", u->vid, u->pid);
					libusb_free_device_list(list, 1);
					return 0;
				}
			}
			if (vendor_matches > 1)
				fprintf(stderr, "reacquire: %u devices share vendor %04x and none matches"
					" the previous product id %04x; guessing the first one that opens\n",
					vendor_matches, u->vid, u->pid);
			/* Pass 2: any product under this vendor. */
			for (k = 0; k < n; k++) {
				struct libusb_device_descriptor d;
				libusb_device_handle *h = NULL;
				int err;
				if (libusb_get_device_descriptor(list[k], &d) < 0)
					continue;
				if (d.idVendor != u->vid)
					continue;
				err = libusb_open(list[k], &h);
				if (err < 0 || !h)
					continue;
				if (adopt(u, h, 0) == 0) {
					if (d.idProduct != u->pid) {
						fprintf(stderr, "reacquire: product id changed %04x -> %04x\n",
							u->pid, d.idProduct);
						u->pid = d.idProduct;
					}
					fprintf(stderr, "reopened %04x:%04x\n", u->vid, u->pid);
					libusb_free_device_list(list, 1);
					return 0;
				}
			}
			libusb_free_device_list(list, 1);
		} else if (list) {
			libusb_free_device_list(list, 1);
		}
		/* Direct /dev/bus/usb fallback whenever libusb fails OR found 0 matching devices. */
		{
			unsigned found_pid = u->pid;
			int dfd = usbfs_open_direct(u->vid, u->pid, 0, &found_pid,
				u->last_bus, sizeof(u->last_bus));
			int strict = 1;
			if (dfd < 0) {
				dfd = usbfs_open_direct(u->vid, u->pid, 1, &found_pid,
					u->last_bus, sizeof(u->last_bus));
				strict = 0;
			}
			if (dfd >= 0) {
				libusb_device_handle *h = NULL;
				if (wrap_direct_fd(u, dfd, &h) == 0 && adopt(u, h, strict) == 0) {
					if (found_pid != u->pid) {
						fprintf(stderr, "reacquire: product id changed %04x -> %04x\n",
							u->pid, found_pid);
						u->pid = found_pid;
					}
					fprintf(stderr, "reopened %04x:%04x\n", u->vid, u->pid);
					return 0;
				}
			}
		}
		usleep(250000);
	}
	return -1;
}

int spd_usb_reacquire(struct spd_usb *u)
{
	if (!u->reacquire || u->reac_left <= 0) {
		fprintf(stderr, "not reopening the device (no attempts left, or reacquire is off)\n");
		return -1;
	}
	u->reac_left--;
	if (u->handle) {
		release_claimed(u);
		/* Old handle, then its wrapped fd (Termux), before grabbing anew. */
		drop_handle(u);
	}
	u->gone = 0;
	u->stalled = 0;
	/* Give the host stack a moment to drop the old node. */
	usleep(300000);
	if (u->sock_mode)
		return grab_sock(u);
	if (u->fd_mode)
		return grab_termux(u);
	return grab_enum(u);
}

/* ---- Read-only `spdhost usb-scan` (v2.2.0) ------------------------------ */

struct usb_scan_entry {
	unsigned bus;
	unsigned dev;
	unsigned vid;
	unsigned pid;
	char speed[16];
	char mfg[64];
	char prod[96];
};

static void sanitize_token(const char *src, char *dst, size_t cap, int keep_spaces)
{
	size_t o = 0;
	int prev_sp = 0;

	if (!dst || cap == 0)
		return;
	if (!src || !src[0]) {
		snprintf(dst, cap, "-");
		return;
	}
	while (*src == ' ' || *src == '\t' || *src == '\r' || *src == '\n')
		src++;
	for (; *src && o + 1 < cap; src++) {
		unsigned char c = (unsigned char)*src;
		if (c == '\r' || c == '\n' || c == '\t')
			continue;
		if (c == ' ') {
			if (!keep_spaces) {
				if (!prev_sp && o > 0)
					dst[o++] = '_';
			} else if (!prev_sp && o > 0) {
				dst[o++] = ' ';
			}
			prev_sp = 1;
		} else if (c >= 0x21 && c <= 0x7e) {
			dst[o++] = (char)c;
			prev_sp = 0;
		}
	}
	while (o > 0 && (dst[o - 1] == ' ' || (!keep_spaces && dst[o - 1] == '_')))
		o--;
	if (o == 0) {
		snprintf(dst, cap, "-");
		return;
	}
	dst[o] = '\0';
}

static void read_sysfs_str(const char *dir, const char *file, char *dst, size_t cap, int keep_spaces)
{
	char p[768], raw[160];
	FILE *fp;
	size_t n;
	int plen;

	plen = snprintf(p, sizeof(p), "%s/%s", dir, file);
	if (plen < 0 || (size_t)plen >= sizeof(p)) {
		sanitize_token(NULL, dst, cap, keep_spaces);
		return;
	}
	fp = fopen(p, "r");
	if (!fp) {
		sanitize_token(NULL, dst, cap, keep_spaces);
		return;
	}
	n = fread(raw, 1, sizeof(raw) - 1, fp);
	fclose(fp);
	raw[n] = '\0';
	sanitize_token(raw, dst, cap, keep_spaces);
}

static void map_sysfs_speed(const char *sp, char *dst, size_t cap)
{
	if (strcmp(sp, "10000") == 0)
		snprintf(dst, cap, "super+");
	else if (strcmp(sp, "5000") == 0)
		snprintf(dst, cap, "super");
	else if (strcmp(sp, "480") == 0)
		snprintf(dst, cap, "high");
	else if (strcmp(sp, "12") == 0)
		snprintf(dst, cap, "full");
	else if (strcmp(sp, "1.5") == 0)
		snprintf(dst, cap, "low");
	else
		snprintf(dst, cap, "unknown");
}

static void map_bcd_speed(uint16_t bcd, char *dst, size_t cap)
{
	if (bcd >= 0x0310)
		snprintf(dst, cap, "super+");
	else if (bcd >= 0x0300)
		snprintf(dst, cap, "super");
	else if (bcd >= 0x0200)
		snprintf(dst, cap, "high");
	else if (bcd >= 0x0110)
		snprintf(dst, cap, "full");
	else
		snprintf(dst, cap, "unknown");
}

static int scan_sysfs_usb(struct usb_scan_entry *out, int cap)
{
	const char *sroot = sysfs_root_dir();
	DIR *d = opendir(sroot);
	struct dirent *de;
	int count = 0;

	if (!d)
		return 0;
	while ((de = readdir(d)) != NULL && count < cap) {
		char dir[512], bstr[32], dstr[32], vstr[32], pstr[32], sp[32];
		int dlen;
		struct usb_scan_entry *e;

		if (de->d_name[0] == '.' || strchr(de->d_name, ':') != NULL)
			continue;
		dlen = snprintf(dir, sizeof(dir), "%s/%s", sroot, de->d_name);
		if (dlen < 0 || (size_t)dlen >= sizeof(dir))
			continue;
		read_sysfs_str(dir, "busnum", bstr, sizeof(bstr), 0);
		read_sysfs_str(dir, "devnum", dstr, sizeof(dstr), 0);
		read_sysfs_str(dir, "idVendor", vstr, sizeof(vstr), 0);
		read_sysfs_str(dir, "idProduct", pstr, sizeof(pstr), 0);
		if (bstr[0] == '-' || dstr[0] == '-' || vstr[0] == '-' || pstr[0] == '-')
			continue;
		e = &out[count++];
		memset(e, 0, sizeof(*e));
		e->bus = (unsigned)strtoul(bstr, NULL, 10);
		e->dev = (unsigned)strtoul(dstr, NULL, 10);
		e->vid = (unsigned)strtoul(vstr, NULL, 16) & 0xffff;
		e->pid = (unsigned)strtoul(pstr, NULL, 16) & 0xffff;
		read_sysfs_str(dir, "speed", sp, sizeof(sp), 0);
		map_sysfs_speed(sp, e->speed, sizeof(e->speed));
		read_sysfs_str(dir, "manufacturer", e->mfg, sizeof(e->mfg), 0);
		read_sysfs_str(dir, "product", e->prod, sizeof(e->prod), 1);
	}
	closedir(d);
	return count;
}

static int has_bus_dev(const struct usb_scan_entry *list, int n, unsigned bus, unsigned dev)
{
	int i;
	for (i = 0; i < n; i++) {
		if (list[i].bus == bus && list[i].dev == dev)
			return 1;
	}
	return 0;
}

static int has_vid_pid(const struct usb_scan_entry *list, int n, unsigned vid, unsigned pid)
{
	int i;
	for (i = 0; i < n; i++) {
		if (list[i].vid == vid && list[i].pid == pid)
			return 1;
	}
	return 0;
}

static int merge_dev_bus_usb(struct usb_scan_entry *out, int count, int cap)
{
	const char *usbfs = usbfs_root_dir();
	DIR *root = opendir(usbfs);
	struct dirent *be;

	if (!root)
		return count;
	while ((be = readdir(root)) != NULL && count < cap) {
		char busdir[512];
		DIR *bd;
		struct dirent *de;
		int blen;

		if (!is_digits_str(be->d_name))
			continue;
		blen = snprintf(busdir, sizeof(busdir), "%s/%s", usbfs, be->d_name);
		if (blen < 0 || (size_t)blen >= sizeof(busdir))
			continue;
		bd = opendir(busdir);
		if (!bd)
			continue;
		while ((de = readdir(bd)) != NULL && count < cap) {
			char node[768];
			uint16_t v = 0, p = 0, bcd = 0;
			unsigned b, dv;
			int nlen;
			struct usb_scan_entry *e;

			if (!is_digits_str(de->d_name))
				continue;
			b = (unsigned)strtoul(be->d_name, NULL, 10);
			dv = (unsigned)strtoul(de->d_name, NULL, 10);
			if (has_bus_dev(out, count, b, dv))
				continue;
			nlen = snprintf(node, sizeof(node), "%s/%s", busdir, de->d_name);
			if (nlen < 0 || (size_t)nlen >= sizeof(node))
				continue;
			if (usbfs_read_desc(node, &v, &p, &bcd) != 0)
				continue;
			e = &out[count++];
			memset(e, 0, sizeof(*e));
			e->bus = b;
			e->dev = dv;
			e->vid = v;
			e->pid = p;
			map_bcd_speed(bcd, e->speed, sizeof(e->speed));
			snprintf(e->mfg, sizeof(e->mfg), "-");
			snprintf(e->prod, sizeof(e->prod), "-");
		}
		closedir(bd);
	}
	closedir(root);
	return count;
}

static int scan_rank(const struct usb_scan_entry *e)
{
	if (e->vid == 0x1782 && e->pid == 0x4d00)
		return 0;
	if (e->vid == 0x1782 && e->pid == 0x4d03)
		return 1;
	if (e->vid == 0x1782)
		return 2;
	return 3;
}

static int scan_entry_cmp(const void *a, const void *b)
{
	const struct usb_scan_entry *ea = (const struct usb_scan_entry *)a;
	const struct usb_scan_entry *eb = (const struct usb_scan_entry *)b;
	int ra = scan_rank(ea);
	int rb = scan_rank(eb);

	if (ra != rb)
		return ra - rb;
	if (ea->bus != eb->bus)
		return ea->bus < eb->bus ? -1 : 1;
	if (ea->dev != eb->dev)
		return ea->dev < eb->dev ? -1 : 1;
	if (ea->vid != eb->vid)
		return ea->vid < eb->vid ? -1 : 1;
	if (ea->pid != eb->pid)
		return ea->pid < eb->pid ? -1 : 1;
	return 0;
}

int spd_usb_scan_print(void)
{
	struct usb_scan_entry entries[64];
	int count = 0;
	const char *no_libusb = getenv("SPDHOST_USB_SCAN_NO_LIBUSB");

	/* 1. Sysfs gives bus/dev/vid/pid/speed/mfg/prod with zero device opens. */
	count = scan_sysfs_usb(entries, 64);

	/* 2. Merge direct /dev/bus/usb/BBB/DDD 18-byte descriptors when sysfs is
	 * restricted or missing. */
	count = merge_dev_bus_usb(entries, count, 64);

	/* 3. Enrich / add any devices only visible via libusb_get_device_list
	 * (avoids libusb_get_bus_number/device_address for mock_fdl2 compatibility). */
	if (!(no_libusb && no_libusb[0] && strcmp(no_libusb, "0") != 0)) {
		libusb_context *ctx = NULL;
		if (libusb_init(&ctx) == 0 && ctx) {
			libusb_device **list = NULL;
			ssize_t n = libusb_get_device_list(ctx, &list);
			if (n > 0 && list) {
				ssize_t k;
				for (k = 0; k < n && count < 64; k++) {
					struct libusb_device_descriptor d;
					if (libusb_get_device_descriptor(list[k], &d) < 0)
						continue;
					if (has_vid_pid(entries, count, d.idVendor, d.idProduct))
						continue;
					entries[count].bus = 0;
					entries[count].dev = 0;
					entries[count].vid = d.idVendor;
					entries[count].pid = d.idProduct;
					snprintf(entries[count].speed, sizeof(entries[count].speed), "%s",
						speed_name(libusb_get_device_speed(list[k])));
					snprintf(entries[count].mfg, sizeof(entries[count].mfg), "-");
					snprintf(entries[count].prod, sizeof(entries[count].prod), "-");
					count++;
				}
				libusb_free_device_list(list, 1);
			}
			libusb_exit(ctx);
		}
	}

	if (count > 1)
		qsort(entries, (size_t)count, sizeof(entries[0]), scan_entry_cmp);
	for (int i = 0; i < count; i++) {
		printf("bus=%u dev=%u vid=%04x pid=%04x speed=%s mfg=%s prod=%s\n",
			entries[i].bus, entries[i].dev, entries[i].vid, entries[i].pid,
			entries[i].speed, entries[i].mfg, entries[i].prod);
	}
	return fflush(stdout) == 0 && !ferror(stdout) ? 0 : 1;
}
