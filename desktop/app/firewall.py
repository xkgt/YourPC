import sys
import ctypes
import subprocess


def configure() -> bool:
    """配置防火墙，返回是否成功"""

    # 如果不是管理员，就启动一个管理员进程，负责添加防火墙
    if not is_admin_mode():
        result = subprocess.run([
            "powershell", "-Command",
            f"Start-Process -FilePath '{sys.executable}' "
            f"-ArgumentList '{__file__} --firewall' "
            f"-Verb RunAs -Wait -PassThru"
        ], shell=True)
        return result.returncode == 0
    # 如果是管理员，并且目的是添加防火墙，则添加后直接退出，否则表示主进程，添加完后继续运行
    else:
        if not is_firewall_set():
            add_firewall()
        if "--firewall" in sys.argv:
            sys.exit(0)
        return True


def is_admin_mode() -> bool:
    """检查当前是否以管理员权限运行"""
    try:
        return ctypes.windll.shell32.IsUserAnAdmin()
    except Exception:
        return False


def add_firewall() -> None:
    """添加防火墙规则允许当前程序通过（开放所有端口）"""
    # 获取当前执行程序路径
    exe_path = sys.executable
    # 使用 PowerShell 添加入站规则
    powershell_cmd_in = (
        f'New-NetFirewallRule -DisplayName "YourPC" '
        f'-Direction Inbound '
        f'-Program "{exe_path}" '
        f'-Action Allow '
        f'-Profile Any'
    )
    subprocess.run(["powershell", "-Command", powershell_cmd_in])

    # 使用 PowerShell 添加出站规则
    powershell_cmd_out = (
        f'New-NetFirewallRule -DisplayName "YourPC" '
        f'-Direction Outbound '
        f'-Program "{exe_path}" '
        f'-Action Allow '
        f'-Profile Any'
    )
    subprocess.run(["powershell", "-Command", powershell_cmd_out])


def is_firewall_set() -> bool:
    """检查防火墙规则是否已设置"""
    try:
        result = subprocess.run([
                "powershell", "-Command",
                'Get-NetFirewallRule -DisplayName "YourPC" -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Name'
            ], capture_output=True, text=True)
        # 如果规则存在，stdout 会包含规则名称
        return len(result.stdout.strip()) > 0
    except Exception:
        return False
