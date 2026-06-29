import json
import pathlib
import sys
from dataclasses import dataclass, asdict
import dacite


@dataclass
class Config:
    nats_url: str = "nats://127.0.0.1:4222"
    server_port: int = 9010
    channel: str = "PC"
    firewall: bool = False
    token: str = ""

    def __post_init__(self):
        """数据类初始化后自动处理"""
        # 如果 token 为空，自动生成
        if not self.token:
            import secrets
            self.token = secrets.token_urlsafe(32)


if getattr(sys, 'frozen', False):
    # 打包环境：exe 即程序本体，其父目录为基准
    base_dir = pathlib.Path(sys.executable).resolve().parent
else:
    # 源码环境：脚本文件所在目录为基准
    base_dir = pathlib.Path(__file__).resolve().parent


def load_config() -> Config:
    try:
        with open(base_dir / "config.json", "r", encoding="utf8") as f:
            return dacite.from_dict(Config, json.load(f))
    except FileNotFoundError:
        return Config()

def save_config(config: Config):
    with open(base_dir / "config.json", "w", encoding="utf8") as f:
        json.dump(asdict(config), f)
