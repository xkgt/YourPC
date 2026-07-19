import win32con
import tempfile
import os
import threading
from PIL import Image
import win32clipboard
import io
from winotify import Notification
from app.config import base_dir


def copy_image_to_clipboard(content: bytes):
    """将图片字节数据复制到系统剪贴板，并弹出可点击打开的通知

    Args:
        content: 图片的原始字节数据（PNG/JPEG 等格式）
    """
    with tempfile.NamedTemporaryFile(delete=False, suffix=".png") as tmp:
        tmp.write(content)
        tmp_path = tmp.name
    
    try:
        img = Image.open(tmp_path)
        output = io.BytesIO()
        img.save(output, format='BMP')
        bmp_data = output.getvalue()[14:]

        win32clipboard.OpenClipboard()
        win32clipboard.EmptyClipboard()
        win32clipboard.SetClipboardData(win32con.CF_DIB, bmp_data)
        win32clipboard.CloseClipboard()

        try:
            toast = Notification(
                app_id="YourPC",
                title="拍摄了张照片",
                msg="在剪贴板里",
                icon=os.path.join(base_dir, "icon.png")
            )
            file_uri = f"file:///{tmp_path.replace(os.sep, '/')}"
            toast.add_actions(label="打开", launch=file_uri)
            toast.show()
        except Exception:
            pass
    finally:
        # 30 秒后删除临时文件，给用户留出点击通知打开的时间
        threading.Timer(30, lambda: os.remove(tmp_path) if os.path.exists(tmp_path) else None).start()