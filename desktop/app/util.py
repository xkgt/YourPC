import sys
import threading
import winreg

import pywintypes
import win32api
import win32con
import win32event
import win32file
import win32pipe
import winerror


class SingleInstance:
    def __init__(self, name="YourPC_SingleInstance", pipe_name="YourPC_Pipe"):
        self.mutex = win32event.CreateMutex(None, False, name)
        self.is_first = win32api.GetLastError() != winerror.ERROR_ALREADY_EXISTS

        self.pipe_name = r"\\.\pipe\{}".format(pipe_name)
        self._callbacks = []

        if self.is_first:
            self._start_pipe_server()

    # -------------------------
    # 注册回调
    # -------------------------
    def on_message(self, func):
        self._callbacks.append(func)
        return func

    def _emit(self, msg: str):
        for cb in self._callbacks:
            try:
                cb(msg)
            except Exception:
                pass

    # -------------------------
    # server（第一个实例）
    # -------------------------
    def _start_pipe_server(self):
        def server():
            while True:
                pipe = win32pipe.CreateNamedPipe(
                    self.pipe_name,
                    win32pipe.PIPE_ACCESS_INBOUND,
                    win32pipe.PIPE_TYPE_MESSAGE | win32pipe.PIPE_WAIT,
                    1, 65536, 65536,
                    0,
                    None
                )

                win32pipe.ConnectNamedPipe(pipe, None)

                try:
                    _, data = win32file.ReadFile(pipe, 65536)
                    msg = data.decode("utf-8")
                    self._emit(msg)
                except Exception:
                    pass
                finally:
                    win32file.CloseHandle(pipe)

        t = threading.Thread(target=server, daemon=True)
        t.start()

    # -------------------------
    # client（第二个实例）
    # -------------------------
    def send(self, msg: str):
        try:
            handle = win32file.CreateFile(
                self.pipe_name,
                win32con.GENERIC_WRITE,
                0,
                None,
                win32con.OPEN_EXISTING,
                0,
                None
            )

            win32file.WriteFile(handle, msg.encode("utf-8"))
            win32file.CloseHandle(handle)

        except pywintypes.error:
            pass

    # -------------------------
    # 单实例判断
    # -------------------------
    def check(self) -> bool:
        return self.is_first


def get_ipv6() -> str:
    """获取本机公网 IPv6 地址"""
    import socket
    try:
        # 获取主机名
        hostname = socket.gethostname()
        # 获取所有 IPv6 网络接口信息
        addr_info = socket.getaddrinfo(hostname, None, socket.AF_INET6)
        
        # 遍历所有 IPv6 地址，返回第一个公网地址
        for info in addr_info:
            ip = info[4][0]
            # 排除本地回环地址 (::1)
            if ip == '::1':
                continue
            # 排除链路本地地址 (fe80::/10)
            if ip.startswith('fe80:'):
                continue
            # 排除唯一本地地址/私有地址 (fc00::/7)
            if ip.startswith('fc') or ip.startswith('fd'):
                continue
            # 排除多播地址 (ff00::/8)
            if ip.startswith('ff'):
                continue
            # 排除 Teredo 隧道地址
            if ip.startswith('2001:0:'):
                continue
            # 排除文档地址 (2001:db8::/32)
            if ip.startswith('2001:db8'):
                continue
            # 剩余的都是公网可路由地址
            return ip
        
        # 如果没有找到任何公网地址，返回本地回环地址
        return '::1'
    except Exception:
        return '::1'


def check_autostart(app_name: str = "YourPC") -> bool:
    """检查是否已设置开机自启"""
    try:
        key = winreg.OpenKey(
            winreg.HKEY_CURRENT_USER,
            r"Software\Microsoft\Windows\CurrentVersion\Run",
            0,
            winreg.KEY_READ
        )
        winreg.QueryValueEx(key, app_name)
        winreg.CloseKey(key)
        return True
    except FileNotFoundError:
        return False
    except Exception:
        return False


def set_autostart(enabled: bool, app_name: str = "YourPC") -> bool:
    """设置开机自启
    
    Args:
        enabled: True 启用，False 禁用
        app_name: 注册表中的名称
    
    Returns:
        是否成功
    """
    try:
        key = winreg.OpenKey(
            winreg.HKEY_CURRENT_USER,
            r"Software\Microsoft\Windows\CurrentVersion\Run",
            0,
            winreg.KEY_SET_VALUE
        )
        
        if enabled:
            # 获取当前执行程序路径，添加 --nogui 参数后台运行
            exe_path = sys.executable
            cmd = f'"{exe_path}" --nogui'
            winreg.SetValueEx(key, app_name, 0, winreg.REG_SZ, cmd)
        else:
            # 删除注册表值
            winreg.DeleteValue(key, app_name)
        
        winreg.CloseKey(key)
        return True
    except Exception:
        return False


def popup_prompt(msg: str):
    win32api.MessageBox(0, msg, "提示", win32con.MB_OK | win32con.MB_ICONINFORMATION)
