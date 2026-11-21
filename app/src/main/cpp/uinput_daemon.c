#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>

static int g_uinput_fd = -1;
static int g_kbd_fd = -1;
static int g_last_in_range = -1;
static int g_last_tip_down = -1;
static int g_last_btn1 = -1;
static int g_last_btn2 = -1;

static int read_exact(int fd, uint8_t *buf, size_t len) {
    size_t total = 0;
    while (total < len) {
        ssize_t n = read(fd, buf + total, len - total);
        if (n < 0) {
            if (errno == EINTR) {
                continue;
            }
            return -1;
        }
        if (n == 0) {
            return 0;
        }
        total += (size_t)n;
    }
    return 1;
}

static int16_t read_i16_le(const uint8_t *p) {
    uint16_t u = (uint16_t)p[0] | ((uint16_t)p[1] << 8);
    int16_t v;
    memcpy(&v, &u, sizeof(v));
    return v;
}

static uint16_t read_u16_le(const uint8_t *p) {
    return (uint16_t)p[0] | ((uint16_t)p[1] << 8);
}

static int32_t read_i32_le(const uint8_t *p) {
    uint32_t u = (uint32_t)p[0]
        | ((uint32_t)p[1] << 8)
        | ((uint32_t)p[2] << 16)
        | ((uint32_t)p[3] << 24);
    int32_t v;
    memcpy(&v, &u, sizeof(v));
    return v;
}

static int set_key_bits(int fd, const int *keys, size_t count) {
    for (size_t i = 0; i < count; i++) {
        if (ioctl(fd, UI_SET_KEYBIT, keys[i]) < 0) {
            return -1;
        }
    }
    return 0;
}

static int write_events(int fd, const struct input_event *events, size_t count) {
    const uint8_t *ptr = (const uint8_t *)events;
    size_t remaining = count * sizeof(*events);
    while (remaining > 0) {
        ssize_t written = write(fd, ptr, remaining);
        if (written < 0) {
            if (errno == EINTR) {
                continue;
            }
            return -errno;
        }
        if (written == 0) {
            return -EIO;
        }
        ptr += (size_t)written;
        remaining -= (size_t)written;
    }
    return 0;
}

static void fill_event(struct input_event *ev, uint16_t type, uint16_t code, int32_t value) {
    memset(ev, 0, sizeof(*ev));
    ev->type = type;
    ev->code = code;
    ev->value = value;
}

static void close_uinput(void) {
    if (g_uinput_fd >= 0) {
        ioctl(g_uinput_fd, UI_DEV_DESTROY);
        close(g_uinput_fd);
        g_uinput_fd = -1;
    }
    if (g_kbd_fd >= 0) {
        ioctl(g_kbd_fd, UI_DEV_DESTROY);
        close(g_kbd_fd);
        g_kbd_fd = -1;
    }
    g_last_in_range = -1;
    g_last_tip_down = -1;
    g_last_btn1 = -1;
    g_last_btn2 = -1;
}

static int open_kbd_uinput(void) {
    int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
    if (fd < 0) {
        return errno ? errno : EIO;
    }

    static const int kbd_ev_bits[] = { EV_SYN, EV_KEY };
    for (size_t i = 0; i < sizeof(kbd_ev_bits) / sizeof(kbd_ev_bits[0]); i++) {
        if (ioctl(fd, UI_SET_EVBIT, kbd_ev_bits[i]) < 0) {
            goto fail;
        }
    }

    static const int krita_keys[] = {
        KEY_ESC,
        KEY_1,
        KEY_2,
        KEY_3,
        KEY_4,
        KEY_5,
        KEY_6,
        KEY_7,
        KEY_8,
        KEY_9,
        KEY_0,
        KEY_MINUS,
        KEY_EQUAL,
        KEY_TAB,
        KEY_E,
        KEY_R,
        KEY_T,
        KEY_Y,
        KEY_I,
        KEY_O,
        KEY_LEFTBRACE,
        KEY_RIGHTBRACE,
        KEY_ENTER,
        KEY_LEFTCTRL,
        KEY_S,
        KEY_D,
        KEY_F,
        KEY_G,
        KEY_K,
        KEY_L,
        KEY_LEFTSHIFT,
        KEY_Z,
        KEY_X,
        KEY_C,
        KEY_V,
        KEY_B,
        KEY_M,
        KEY_LEFTALT,
        KEY_SPACE,
        KEY_F1,
        KEY_F2,
        KEY_F3,
        KEY_F4,
        KEY_F5,
        KEY_F6,
        KEY_F7,
        KEY_F8,
        KEY_F9,
        KEY_F10,
        KEY_F11,
        KEY_F12,
        KEY_DELETE,
    };
    if (set_key_bits(fd, krita_keys, sizeof(krita_keys) / sizeof(krita_keys[0])) < 0) {
        goto fail;
    }

    struct uinput_user_dev uidev;
    memset(&uidev, 0, sizeof(uidev));
    static const char dev_name[] = "HS610 Virtual Keys";
    memcpy(uidev.name, dev_name, sizeof(dev_name));
    uidev.id.bustype = BUS_USB;
    uidev.id.vendor = 0x256c;
    uidev.id.product = 0x006f;
    uidev.id.version = 1;

    if (write(fd, &uidev, sizeof(uidev)) != (ssize_t)sizeof(uidev)) {
        goto fail;
    }

    if (ioctl(fd, UI_DEV_CREATE) < 0) {
        goto fail;
    }

    g_kbd_fd = fd;
    return 0;

fail:
    {
        int err = errno ? errno : EIO;
        close(fd);
        return err;
    }
}

static int open_uinput(int max_x, int max_y) {
    if (max_x <= 0 || max_y <= 0) {
        return EINVAL;
    }

    close_uinput();

    int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
    if (fd < 0) {
        return errno ? errno : EIO;
    }

    static const int ev_bits[] = { EV_SYN, EV_KEY, EV_ABS };
    for (size_t i = 0; i < sizeof(ev_bits) / sizeof(ev_bits[0]); i++) {
        if (ioctl(fd, UI_SET_EVBIT, ev_bits[i]) < 0) {
            goto fail;
        }
    }

#if defined(UI_SET_PROPBIT) && defined(INPUT_PROP_POINTER)
    if (ioctl(fd, UI_SET_PROPBIT, INPUT_PROP_POINTER) < 0) {
        goto fail;
    }
#endif

    static const int stylus_keys[] = {
        BTN_TOOL_PEN,
        BTN_TOUCH,
        BTN_STYLUS,
        BTN_STYLUS2,
    };
    if (set_key_bits(fd, stylus_keys, sizeof(stylus_keys) / sizeof(stylus_keys[0])) < 0) {
        goto fail;
    }

    static const int abs_bits[] = {
        ABS_X,
        ABS_Y,
        ABS_PRESSURE,
        ABS_TILT_X,
        ABS_TILT_Y,
    };
    for (size_t i = 0; i < sizeof(abs_bits) / sizeof(abs_bits[0]); i++) {
        if (ioctl(fd, UI_SET_ABSBIT, abs_bits[i]) < 0) {
            goto fail;
        }
    }

    struct uinput_user_dev uidev;
    memset(&uidev, 0, sizeof(uidev));
    static const char dev_name[] = "HS610 Virtual Stylus";
    memcpy(uidev.name, dev_name, sizeof(dev_name));
    uidev.id.bustype = BUS_USB;
    uidev.id.vendor = 0x256c;
    uidev.id.product = 0x006e;
    uidev.id.version = 1;

    uidev.absmin[ABS_X] = 0;
    uidev.absmax[ABS_X] = max_x;
    uidev.absmin[ABS_Y] = 0;
    uidev.absmax[ABS_Y] = max_y;
    uidev.absmin[ABS_PRESSURE] = 0;
    uidev.absmax[ABS_PRESSURE] = 8191;
    uidev.absmin[ABS_TILT_X] = -60;
    uidev.absmax[ABS_TILT_X] = 60;
    uidev.absmin[ABS_TILT_Y] = -60;
    uidev.absmax[ABS_TILT_Y] = 60;

    if (write(fd, &uidev, sizeof(uidev)) != (ssize_t)sizeof(uidev)) {
        goto fail;
    }

    if (ioctl(fd, UI_DEV_CREATE) < 0) {
        goto fail;
    }

    g_uinput_fd = fd;

    int kbd_err = open_kbd_uinput();
    if (kbd_err != 0) {
        close_uinput();
        return kbd_err;
    }

    return 0;

fail:
    {
        int err = errno ? errno : EIO;
        close(fd);
        return err;
    }
}

static int emit_stylus(
    int32_t x,
    int32_t y,
    int32_t pressure,
    int32_t tilt_x,
    int32_t tilt_y,
    int in_range,
    int tip_down,
    int btn1,
    int btn2
) {
    if (g_uinput_fd < 0) {
        return -EBADF;
    }

    int ir = in_range ? 1 : 0;
    int td = tip_down ? 1 : 0;
    int b1 = btn1 ? 1 : 0;
    int b2 = btn2 ? 1 : 0;

    struct input_event events[10];
    size_t count = 0;
    if (ir != g_last_in_range) {
        fill_event(&events[count++], EV_KEY, BTN_TOOL_PEN, ir);
        g_last_in_range = ir;
    }
    if (td != g_last_tip_down) {
        fill_event(&events[count++], EV_KEY, BTN_TOUCH, td);
        g_last_tip_down = td;
    }
    if (b1 != g_last_btn1) {
        fill_event(&events[count++], EV_KEY, BTN_STYLUS, b1);
        g_last_btn1 = b1;
    }
    if (b2 != g_last_btn2) {
        fill_event(&events[count++], EV_KEY, BTN_STYLUS2, b2);
        g_last_btn2 = b2;
    }
    fill_event(&events[count++], EV_ABS, ABS_X, x);
    fill_event(&events[count++], EV_ABS, ABS_Y, y);
    fill_event(&events[count++], EV_ABS, ABS_PRESSURE, pressure);
    fill_event(&events[count++], EV_ABS, ABS_TILT_X, tilt_x);
    fill_event(&events[count++], EV_ABS, ABS_TILT_Y, tilt_y);
    fill_event(&events[count++], EV_SYN, SYN_REPORT, 0);

    return write_events(g_uinput_fd, events, count);
}

static int emit_key(int key_code, int down) {
    if (g_kbd_fd < 0) {
        return -EBADF;
    }
    if (key_code < 0 || key_code > KEY_MAX) {
        return -EINVAL;
    }

    struct input_event events[2];
    fill_event(&events[0], EV_KEY, (uint16_t)key_code, down ? 1 : 0);
    fill_event(&events[1], EV_SYN, SYN_REPORT, 0);

    return write_events(g_kbd_fd, events, 2);
}

int main(int argc, char **argv) {
    int max_x = 2559;
    int max_y = 1599;

    if (argc >= 2) {
        int v = atoi(argv[1]);
        if (v > 0) {
            max_x = v;
        }
    }
    if (argc >= 3) {
        int v = atoi(argv[2]);
        if (v > 0) {
            max_y = v;
        }
    }

    int err = open_uinput(max_x, max_y);
    if (err != 0) {
        fprintf(stdout, "ERR %d %s\n", err, strerror(err));
        fflush(stdout);
        return 1;
    }

    fprintf(stdout, "READY %d %d\n", max_x, max_y);
    fflush(stdout);

    int binary_mode = (argc >= 4 && strcmp(argv[3], "--bin") == 0);

    if (binary_mode) {
        uint8_t frame[20];
        while (read_exact(STDIN_FILENO, frame, sizeof(frame)) == 1) {
            uint8_t cmd = frame[0];
            if (cmd == 'S') {
                uint8_t flags = frame[1];
                int32_t tilt_x = read_i16_le(&frame[2]);
                int32_t tilt_y = read_i16_le(&frame[4]);
                int32_t pressure = (int32_t)read_u16_le(&frame[6]);
                int32_t x = read_i32_le(&frame[8]);
                int32_t y = read_i32_le(&frame[12]);
                int in_range = (flags & 0x01) != 0;
                int tip_down = (flags & 0x02) != 0;
                int btn1 = (flags & 0x04) != 0;
                int btn2 = (flags & 0x08) != 0;
                int rc = emit_stylus(x, y, pressure, tilt_x, tilt_y, in_range, tip_down, btn1, btn2);
                if (rc < 0) {
                    fprintf(stderr, "emit_stylus failed: %d\n", rc);
                }
            } else if (cmd == 'K') {
                int down = frame[1] != 0 ? 1 : 0;
                int key_code = (int)read_i16_le(&frame[2]);
                int rc = emit_key(key_code, down);
                if (rc < 0) {
                    fprintf(stderr, "emit_key failed: %d\n", rc);
                }
            } else if (cmd == 'R') {
                int32_t new_x = read_i32_le(&frame[8]);
                int32_t new_y = read_i32_le(&frame[12]);
                err = open_uinput((int)new_x, (int)new_y);
                if (err != 0) {
                    fprintf(stdout, "ERR %d %s\n", err, strerror(err));
                } else {
                    max_x = (int)new_x;
                    max_y = (int)new_y;
                    fprintf(stdout, "READY %d %d\n", max_x, max_y);
                }
                fflush(stdout);
            } else if (cmd == 'Q') {
                break;
            }
        }
    } else {
        char line[256];
        while (fgets(line, sizeof(line), stdin) != NULL) {
            if (line[0] == 'S') {
                int32_t x = 0, y = 0, pressure = 0, tilt_x = 0, tilt_y = 0;
                int in_range = 0, tip_down = 0, btn1 = 0, btn2 = 0;
                if (sscanf(line + 1, "%d %d %d %d %d %d %d %d %d",
                           &x, &y, &pressure, &tilt_x, &tilt_y,
                           &in_range, &tip_down, &btn1, &btn2) == 9) {
                    int rc = emit_stylus(x, y, pressure, tilt_x, tilt_y, in_range, tip_down, btn1, btn2);
                    if (rc < 0) {
                        fprintf(stderr, "emit_stylus failed: %d\n", rc);
                    }
                }
            } else if (line[0] == 'K') {
                int key_code = 0, down = 0;
                if (sscanf(line + 1, "%d %d", &key_code, &down) == 2) {
                    int rc = emit_key(key_code, down);
                    if (rc < 0) {
                        fprintf(stderr, "emit_key failed: %d\n", rc);
                    }
                }
            } else if (line[0] == 'R') {
                int new_x = 0, new_y = 0;
                if (sscanf(line + 1, "%d %d", &new_x, &new_y) == 2) {
                    err = open_uinput(new_x, new_y);
                    if (err != 0) {
                        fprintf(stdout, "ERR %d %s\n", err, strerror(err));
                    } else {
                        max_x = new_x;
                        max_y = new_y;
                        fprintf(stdout, "READY %d %d\n", max_x, max_y);
                    }
                    fflush(stdout);
                }
            } else if (line[0] == 'Q') {
                break;
            }
        }
    }

    close_uinput();
    return 0;
}
