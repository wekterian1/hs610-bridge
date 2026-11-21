#include <errno.h>
#include <fcntl.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <stdint.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>

/*
 * Virtual stylus + Krita shortcut keyboard backed by /dev/uinput.
 * Avoids <jni.h> (jni_md.h is not on Termux clang's default include path);
 * JNIEnv* and jobject/jclass are passed as opaque pointers.
 */

static int g_uinput_fd = -1;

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

static void close_internal(void) {
    if (g_uinput_fd >= 0) {
        ioctl(g_uinput_fd, UI_DEV_DESTROY);
        close(g_uinput_fd);
        g_uinput_fd = -1;
    }
}

__attribute__((visibility("default")))
int32_t Java_com_example_hs610bridge_UinputStylus_nativeOpen(
    void *env,
    void *thiz,
    int32_t max_x,
    int32_t max_y
) {
    (void)env;
    (void)thiz;

    if (max_x <= 0 || max_y <= 0) {
        return -EINVAL;
    }

    close_internal();

    int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK);
    if (fd < 0) {
        return -errno;
    }

    static const int ev_bits[] = { EV_SYN, EV_KEY, EV_ABS };
    for (size_t i = 0; i < sizeof(ev_bits) / sizeof(ev_bits[0]); i++) {
        if (ioctl(fd, UI_SET_EVBIT, ev_bits[i]) < 0) {
            goto fail;
        }
    }

#if defined(UI_SET_PROPBIT) && defined(INPUT_PROP_DIRECT)
    if (ioctl(fd, UI_SET_PROPBIT, INPUT_PROP_DIRECT) < 0) {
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
    uidev.id.bustype = BUS_VIRTUAL;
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
    return 0;

fail:
    {
        int err = errno ? errno : EIO;
        close(fd);
        return -err;
    }
}

__attribute__((visibility("default")))
int32_t Java_com_example_hs610bridge_UinputStylus_nativeEmitStylus(
    void *env,
    void *thiz,
    int32_t x,
    int32_t y,
    int32_t pressure,
    int32_t tilt_x,
    int32_t tilt_y,
    uint8_t in_range,
    uint8_t tip_down,
    uint8_t btn1,
    uint8_t btn2
) {
    (void)env;
    (void)thiz;

    if (g_uinput_fd < 0) {
        return -EBADF;
    }

    struct input_event events[10];
    fill_event(&events[0], EV_KEY, BTN_TOOL_PEN, in_range ? 1 : 0);
    fill_event(&events[1], EV_KEY, BTN_TOUCH, tip_down ? 1 : 0);
    fill_event(&events[2], EV_KEY, BTN_STYLUS, btn1 ? 1 : 0);
    fill_event(&events[3], EV_KEY, BTN_STYLUS2, btn2 ? 1 : 0);
    fill_event(&events[4], EV_ABS, ABS_X, x);
    fill_event(&events[5], EV_ABS, ABS_Y, y);
    fill_event(&events[6], EV_ABS, ABS_PRESSURE, pressure);
    fill_event(&events[7], EV_ABS, ABS_TILT_X, tilt_x);
    fill_event(&events[8], EV_ABS, ABS_TILT_Y, tilt_y);
    fill_event(&events[9], EV_SYN, SYN_REPORT, 0);

    return write_events(g_uinput_fd, events, 10);
}

__attribute__((visibility("default")))
int32_t Java_com_example_hs610bridge_UinputStylus_nativeEmitKey(
    void *env,
    void *thiz,
    int32_t key_code,
    uint8_t down
) {
    (void)env;
    (void)thiz;

    if (g_uinput_fd < 0) {
        return -EBADF;
    }
    if (key_code < 0 || key_code > KEY_MAX) {
        return -EINVAL;
    }

    struct input_event events[2];
    fill_event(&events[0], EV_KEY, (uint16_t)key_code, down ? 1 : 0);
    fill_event(&events[1], EV_SYN, SYN_REPORT, 0);

    return write_events(g_uinput_fd, events, 2);
}

__attribute__((visibility("default")))
void Java_com_example_hs610bridge_UinputStylus_nativeClose(void *env, void *thiz) {
    (void)env;
    (void)thiz;
    close_internal();
}
