import logging
import sys
from app.config import load_config, save_config, base_dir

logging.basicConfig(level=logging.INFO, handlers=[logging.StreamHandler(), logging.FileHandler(base_dir / 'app.log')])

from app import firewall


logger = logging.getLogger(__name__)
logger.info("loading config")
config = load_config()
if not config.firewall:
    logger.info("configuring firewall")
    if not firewall.configure():
        from util import popup_prompt
        popup_prompt("无法添加防火墙设置，请以管理员身份运行程序")
        sys.exit(1)
config.firewall = True
save_config(config)

from app.natsm import NATSManager
from app.web import WebManager
from app.gui import GUI
from app.util import SingleInstance, popup_prompt
import asyncio

# 单例模式检测
logger.info("checking for single instance")
single_instance = SingleInstance()
if not single_instance.check():
    logger.info("another instance is running, send open-config request")
    single_instance.send("open-config")
    sys.exit(0)
logger.info("creating gui")
gui = GUI(config, on_change=lambda: asyncio.run_coroutine_threadsafe(config_setup(), loop))
single_instance.on_message(lambda _: gui.show())

webmanager = WebManager()
natsmanager = NATSManager()
loop = asyncio.new_event_loop()

class NATSError(Exception):
    pass

async def config_setup():
    try:
        await setup()
    except NATSError:
        popup_prompt("YourPC：NATS服务连接失败")
        raise
    else:
        popup_prompt("配置成功")


async def setup():
    try:
        await webmanager.setup(config.server_port, config.token)
    except Exception as e:
        logger.error(e)
        popup_prompt("YourPC：无法启动Web服务，请修改端口或查看日志")
        raise
    try:
        await natsmanager.setup(config)
    except Exception as e:
        logger.error(e)
        raise NATSError(e)
    save_config(config)


async def close():
    await webmanager.close()
    await natsmanager.close()
    loop.stop()


if __name__ == '__main__':
    import threading

    def loop_run():
        asyncio.set_event_loop(loop)
        loop.run_forever()

    logger.info("running")
    loop_thread = threading.Thread(target=loop_run, daemon=True)
    loop_thread.start()
    future = asyncio.run_coroutine_threadsafe(setup(), loop)
    try:
        future.result()  # 可能因为服务器启动失败而报错，是正常现象
    except Exception:
        ...
    gui.show("--nogui" in sys.argv)  # 堵塞
    logger.info("destroying")
    future = asyncio.run_coroutine_threadsafe(close(), loop)
    try:
        future.result(timeout=1)
    except TimeoutError:  # 不知道哪个包创建任务不给他关掉，没办法
        ...
    logger.info("done")
