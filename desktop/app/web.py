import asyncio
import logging

from fastapi import FastAPI, UploadFile, File, Header, HTTPException, Depends
import uvicorn

from app.clipboard import copy_image_to_clipboard

logger = logging.getLogger(__name__)
app = FastAPI(title="YourPC")


def verify_token(authorization: str = Header(None)):
    """验证 API Token"""
    if not authorization:
        raise HTTPException(status_code=401, detail="缺少认证信息")

    # 支持 "Bearer <token>" 格式
    if authorization.startswith("Bearer "):
        token = authorization[7:]  # 去掉 "Bearer " 前缀
    else:
        token = authorization

    if token != app.state.token:
        raise HTTPException(status_code=403, detail="Token 无效")


@app.put("/image")
async def put_image(file: UploadFile = File(...), _=Depends(verify_token)):
    """接收图片文件，保存到临时文件，然后复制到系统剪贴板"""
    try:
        content = await file.read()
        copy_image_to_clipboard(content)
        logger.info("Image copied to clipboard")
        return {"status": "success", "message": "图片已复制到剪贴板"}
    except Exception as e:
        logger.error(f"Error processing image: {e}")
        return {"status": "error", "message": str(e)}


class WebManager:
    def __init__(self):
        self.task = None
        self.server: uvicorn.Server | None = None

    async def close(self):
        if self.task:
            logger.info("Closing server...")
            self.server.should_exit = True
            await self.task
            logger.info("Server closed")

    async def setup(self, port, token):
        await self.close()
        app.state.token = token
        config = uvicorn.config.Config(app=app, host="::", port=port, log_config=None)
        self.server = uvicorn.Server(config)
        logger.info("Starting server...")
        self.task = asyncio.create_task(self.server.serve())