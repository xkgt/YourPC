import asyncio
import logging

from fastapi import FastAPI, UploadFile, File, Header, HTTPException, Depends
import uvicorn
import tempfile
import os
from PIL import Image
import win32clipboard
import win32con
import io
from winotify import Notification

from app.config import base_dir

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
        # 读取上传的文件内容
        content = await file.read()
        
        # 保存到临时文件
        with tempfile.NamedTemporaryFile(delete=False, suffix=".png") as tmp_file:
            tmp_file.write(content)
            tmp_path = tmp_file.name
        
        try:
            # 使用 PIL 打开图片
            img = Image.open(tmp_path)
            
            # 转换为 BMP 格式（Windows 剪贴板需要）
            output = io.BytesIO()
            img.save(output, format='BMP')
            bmp_data = output.getvalue()[14:]  # 跳过 BMP 文件头
            logger.info(f"Image saved to {tmp_path}")

            # 使用 win32clipboard 复制到系统剪贴板
            win32clipboard.OpenClipboard()
            win32clipboard.EmptyClipboard()
            win32clipboard.SetClipboardData(win32con.CF_DIB, bmp_data)
            win32clipboard.CloseClipboard()
            logger.info("Image copied to clipboard")
            
            # 弹出通知
            try:
                toast = Notification(
                    app_id="YourPC",
                    title="拍摄了张照片",
                    msg="在剪贴板里",
                    icon=os.path.join(base_dir, "icon.png")  # 可选：自定义图标
                )
                toast.show()
            except Exception as e:
                logger.warning(f"Failed to show notification: {e}")
            
            return {"status": "success", "message": "图片已复制到剪贴板"}
        finally:
            # 清理临时文件
            if os.path.exists(tmp_path):
                os.remove(tmp_path)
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