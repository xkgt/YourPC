import asyncio
import json
import logging

from nats.aio.client import Client
from nats.aio.msg import Msg
from app import util
from app.config import Config
from app.clipboard import  copy_image_to_clipboard

logger = logging.getLogger(__name__)


class NATSManager:
    def __init__(self):
        self.client: Client | None = None
        self.config: Config | None = None

    async def setup(self, config: Config):
        await self.close()
        self.config = config
        self.client = Client()
        logger.info("Connecting to NATS server")
        # NATS这个库连接失败后居然会卡死在这行……
        await asyncio.wait_for(
            self.client.connect(config.nats_url),
            timeout=3
        )
        await self.client.subscribe(config.channel, cb=self.handle)
        logger.info("Subscribed to channel")

    async def close(self):
        if self.client:
            logger.info("Closing NATS client")
            await self.client.close()
            logger.info("NATS client closed")

    async def handle(self, msg: Msg):
        if msg.data == b"get_address":
            logger.info("Handling get_address request")
            payload = {
                "address": f"http://[{util.get_ipv6()}]:{self.config.server_port}",
                "token": self.config.token
            }
            await msg.respond(json.dumps(payload).encode("utf8"))
        elif msg.data.startswith(b"image"):
            try:
                content = msg.data[5:]
                copy_image_to_clipboard(content)
                logger.info("Image copied to clipboard")
                resp = {"status": "success", "message": "图片已复制到剪贴板"}
            except Exception as e:
                logger.error(f"Error processing image: {e}")
                resp = {"status": "error", "message": str(e)}
            await msg.respond(json.dumps(resp).encode("utf8"))