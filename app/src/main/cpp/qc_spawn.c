#define _GNU_SOURCE

#include <jni.h>

#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/prctl.h>
#include <sys/resource.h>
#include <sys/syscall.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

static char **copy_string_array(JNIEnv *env, jobjectArray array) {
    jsize count = (*env)->GetArrayLength(env, array);
    char **copy = calloc((size_t)count + 1, sizeof(char *));
    if (copy == NULL) {
        return NULL;
    }
    for (jsize index = 0; index < count; index++) {
        jstring element = (jstring)(*env)->GetObjectArrayElement(env, array, index);
        if (element == NULL) {
            goto fail;
        }
        const char *chars = (*env)->GetStringUTFChars(env, element, NULL);
        if (chars == NULL) {
            (*env)->DeleteLocalRef(env, element);
            goto fail;
        }
        copy[index] = strdup(chars);
        (*env)->ReleaseStringUTFChars(env, element, chars);
        (*env)->DeleteLocalRef(env, element);
        if (copy[index] == NULL) {
            goto fail;
        }
    }
    return copy;

fail:
    for (jsize index = 0; index < count; index++) {
        free(copy[index]);
    }
    free(copy);
    return NULL;
}

static void free_string_array(char **array) {
    if (array == NULL) {
        return;
    }
    for (char **entry = array; *entry != NULL; entry++) {
        free(*entry);
    }
    free(array);
}

static void close_inherited_descriptors(int keep_fd) {
#ifdef __NR_close_range
    if (keep_fd < 3 && syscall(__NR_close_range, 3, ~0U, 0) == 0) {
        return;
    }
#endif
    struct rlimit limit;
    int highest = 1024;
    if (getrlimit(RLIMIT_NOFILE, &limit) == 0 && limit.rlim_cur != RLIM_INFINITY) {
        highest = limit.rlim_cur < 65536 ? (int)limit.rlim_cur : 65536;
    }
    for (int fd = 3; fd < highest; fd++) {
        if (fd != keep_fd) {
            close(fd);
        }
    }
}

static jintArray result_array(JNIEnv *env, jint pid, jint read_fd, jint write_fd) {
    jintArray result = (*env)->NewIntArray(env, 3);
    if (result == NULL) {
        return NULL;
    }
    jint values[3] = {pid, read_fd, write_fd};
    (*env)->SetIntArrayRegion(env, result, 0, 3, values);
    return result;
}

JNIEXPORT jintArray JNICALL
Java_dev_quickcode_mobile_data_runtime_NativeProcess_nativeSpawn(
        JNIEnv *env, jclass clazz,
        jobjectArray java_argv, jobjectArray java_env, jstring java_cwd) {
    (void)clazz;

    char **argv = copy_string_array(env, java_argv);
    char **envp = copy_string_array(env, java_env);
    const char *cwd_chars = (*env)->GetStringUTFChars(env, java_cwd, NULL);
    char *cwd = cwd_chars != NULL ? strdup(cwd_chars) : NULL;
    if (cwd_chars != NULL) {
        (*env)->ReleaseStringUTFChars(env, java_cwd, cwd_chars);
    }

    if (argv == NULL || envp == NULL || cwd == NULL || argv[0] == NULL) {
        free_string_array(argv);
        free_string_array(envp);
        free(cwd);
        return NULL;
    }

    int stdin_pipe[2] = {-1, -1};
    int stdout_pipe[2] = {-1, -1};
    if (pipe2(stdin_pipe, O_CLOEXEC) != 0 || pipe2(stdout_pipe, O_CLOEXEC) != 0) {
        goto failure;
    }

    pid_t pid = fork();
    if (pid < 0) {
        goto failure;
    }

    if (pid == 0) {
        if (setsid() < 0) {
            _exit(70);
        }
        dup2(stdin_pipe[0], STDIN_FILENO);
        dup2(stdout_pipe[1], STDOUT_FILENO);
        dup2(stdout_pipe[1], STDERR_FILENO);
        close(stdin_pipe[0]);
        close(stdin_pipe[1]);
        close(stdout_pipe[0]);
        close(stdout_pipe[1]);

        close_inherited_descriptors(-1);
        prctl(PR_SET_DUMPABLE, 1, 0, 0, 0);

        if (chdir(cwd) != 0) {
            _exit(72);
        }
        execve(argv[0], argv, envp);
        _exit(errno != 0 ? errno : 73);
    }

    free_string_array(argv);
    free_string_array(envp);
    free(cwd);
    close(stdin_pipe[0]);
    close(stdout_pipe[1]);
    jintArray result = result_array(env, (jint)pid, (jint)stdout_pipe[0], (jint)stdin_pipe[1]);
    if (result == NULL) {
        close(stdout_pipe[0]);
        close(stdin_pipe[1]);
        killpg(pid, SIGKILL);
        kill(pid, SIGKILL);
        int status = 0;
        while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
        return NULL;
    }
    return result;

failure:
    if (stdin_pipe[0] >= 0) close(stdin_pipe[0]);
    if (stdin_pipe[1] >= 0) close(stdin_pipe[1]);
    if (stdout_pipe[0] >= 0) close(stdout_pipe[0]);
    if (stdout_pipe[1] >= 0) close(stdout_pipe[1]);
    free_string_array(argv);
    free_string_array(envp);
    free(cwd);
    return NULL;
}

/** Spawns a child process bound to a real /dev/ptmx pseudo-terminal; returns [pid, ptmFd]. */
JNIEXPORT jintArray JNICALL
Java_dev_quickcode_mobile_data_runtime_NativeProcess_nativeSpawnPty(
        JNIEnv *env, jclass clazz,
        jobjectArray java_argv, jobjectArray java_env, jstring java_cwd,
        jint rows, jint cols) {
    (void)clazz;

    char **argv = copy_string_array(env, java_argv);
    char **envp = copy_string_array(env, java_env);
    const char *cwd_chars = (*env)->GetStringUTFChars(env, java_cwd, NULL);
    char *cwd = cwd_chars != NULL ? strdup(cwd_chars) : NULL;
    if (cwd_chars != NULL) {
        (*env)->ReleaseStringUTFChars(env, java_cwd, cwd_chars);
    }

    if (argv == NULL || envp == NULL || cwd == NULL || argv[0] == NULL) {
        free_string_array(argv);
        free_string_array(envp);
        free(cwd);
        return NULL;
    }

    int ptm = open("/dev/ptmx", O_RDWR | O_CLOEXEC);
    if (ptm < 0) {
        goto pty_fail;
    }
    char pts_name[64];
    if (grantpt(ptm) != 0 || unlockpt(ptm) != 0 || ptsname_r(ptm, pts_name, sizeof(pts_name)) != 0) {
        close(ptm);
        goto pty_fail;
    }

    struct termios tios;
    if (tcgetattr(ptm, &tios) == 0) {
        tios.c_iflag |= IUTF8;
        tios.c_iflag &= ~(IXON | IXOFF);
        tcsetattr(ptm, TCSANOW, &tios);
    }

    struct winsize sz;
    memset(&sz, 0, sizeof(sz));
    sz.ws_row = (unsigned short)(rows > 0 ? rows : 32);
    sz.ws_col = (unsigned short)(cols > 0 ? cols : 80);
    ioctl(ptm, TIOCSWINSZ, &sz);

    pid_t pid = fork();
    if (pid < 0) {
        close(ptm);
        goto pty_fail;
    }

    if (pid == 0) {
        close(ptm);
        if (setsid() < 0) _exit(70);
        int pts = open(pts_name, O_RDWR);
        if (pts < 0) _exit(71);
        ioctl(pts, TIOCSCTTY, 0);
        dup2(pts, STDIN_FILENO);
        dup2(pts, STDOUT_FILENO);
        dup2(pts, STDERR_FILENO);
        if (pts > STDERR_FILENO) close(pts);

        close_inherited_descriptors(-1);
        prctl(PR_SET_DUMPABLE, 1, 0, 0, 0);
        if (chdir(cwd) != 0) _exit(72);
        execve(argv[0], argv, envp);
        _exit(errno != 0 ? errno : 73);
    }

    free_string_array(argv);
    free_string_array(envp);
    free(cwd);

    jintArray result = (*env)->NewIntArray(env, 2);
    if (result == NULL) {
        close(ptm);
        killpg(pid, SIGKILL);
        return NULL;
    }
    jint values[2] = {(jint)pid, (jint)ptm};
    (*env)->SetIntArrayRegion(env, result, 0, 2, values);
    return result;

pty_fail:
    free_string_array(argv);
    free_string_array(envp);
    free(cwd);
    return NULL;
}

JNIEXPORT void JNICALL
Java_dev_quickcode_mobile_data_runtime_NativeProcess_nativeSetPtyWindowSize(
        JNIEnv *env, jclass clazz, jint fd, jint rows, jint cols) {
    (void)env;
    (void)clazz;
    if (fd < 0) return;
    struct winsize sz;
    memset(&sz, 0, sizeof(sz));
    sz.ws_row = (unsigned short)(rows > 0 ? rows : 32);
    sz.ws_col = (unsigned short)(cols > 0 ? cols : 80);
    ioctl(fd, TIOCSWINSZ, &sz);
}

JNIEXPORT jint JNICALL
Java_dev_quickcode_mobile_data_runtime_NativeProcess_nativeWaitFor(
        JNIEnv *env, jclass clazz, jint pid) {
    (void)env;
    (void)clazz;
    int status = 0;
    while (waitpid((pid_t)pid, &status, 0) < 0) {
        if (errno != EINTR) {
            return -1;
        }
    }
    if (WIFEXITED(status)) {
        return (jint)WEXITSTATUS(status);
    }
    if (WIFSIGNALED(status)) {
        return (jint)(128 + WTERMSIG(status));
    }
    return -1;
}

JNIEXPORT jint JNICALL
Java_dev_quickcode_mobile_data_runtime_NativeProcess_nativeSendSignal(
        JNIEnv *env, jclass clazz, jint pid, jint signal_number) {
    (void)env;
    (void)clazz;
    if (killpg((pid_t)pid, (int)signal_number) == 0) {
        return 0;
    }
    return kill((pid_t)pid, (int)signal_number) == 0 ? 0 : errno;
}

JNIEXPORT void JNICALL
Java_dev_quickcode_mobile_data_runtime_NativeProcess_nativeClose(
        JNIEnv *env, jclass clazz, jint fd) {
    (void)env;
    (void)clazz;
    if (fd >= 0) {
        close(fd);
    }
}
