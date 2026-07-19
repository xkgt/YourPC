import json

import customtkinter as ctk
import qrcode
from customtkinter import CTkImage

from app import util
from app.config import Config
from app.util import popup_prompt


class GUI:
    def __init__(self, config: Config = None, on_change: callable = None):
        self.config = config
        self.on_change = on_change
        self.autostart_enabled = False
        self.app = None  # 保存窗口实例
        self._is_initialized = False  # 标记是否已初始化
        self.qr_label = None  # 二维码标签
        
        # 设置主题
        ctk.set_appearance_mode("dark")
        ctk.set_default_color_theme("blue")

    def show(self, hide=False):
        """显示主窗口"""
        # 如果窗口已存在，直接显示
        if self.app is not None:
            self.app.deiconify()
            self.app.focus_force()
            return
        
        # 创建新窗口
        self.app = ctk.CTk()
        self.app.title("YourPC 配置")
        self.app.geometry("450x450")
        self.app.resizable(False, False)
        
        # 拦截窗口关闭事件，改为隐藏
        self.app.protocol("WM_DELETE_WINDOW", self._on_hide)
        
        # 标题
        title = ctk.CTkLabel(
            self.app, 
            text="YourPC 配置", 
            font=("Microsoft YaHei", 20, "bold")
        )
        title.pack(pady=10)
        
        # 配置表单框架
        form_frame = ctk.CTkFrame(self.app)
        form_frame.pack(pady=8, padx=30, fill="both", expand=True)
        
        # NATS URL 输入框
        ctk.CTkLabel(form_frame, text="NATS URL:", font=("Microsoft YaHei", 12)).grid(
            row=0, column=0, padx=15, pady=12, sticky="w"
        )
        self.nats_url_var = ctk.StringVar(value=self.config.nats_url if self.config else "")
        self.nats_url_entry = ctk.CTkEntry(
            form_frame, 
            textvariable=self.nats_url_var,
            width=200,
            show="*"
        )
        self.nats_url_entry.grid(row=0, column=1, padx=15, pady=12)
        # 焦点事件：编辑时显示明文，失焦时隐藏
        self.nats_url_entry.bind("<FocusIn>", lambda e: self.nats_url_entry.configure(show=""))
        self.nats_url_entry.bind("<FocusOut>", lambda e: self.nats_url_entry.configure(show="*"))
        
        # Server Port 输入框
        ctk.CTkLabel(form_frame, text="服务器端口:", font=("Microsoft YaHei", 12)).grid(
            row=1, column=0, padx=15, pady=12, sticky="w"
        )
        self.server_port_var = ctk.StringVar(value=str(self.config.server_port) if self.config else "8080")
        self.server_port_entry = ctk.CTkEntry(
            form_frame, 
            textvariable=self.server_port_var,
            width=200
        )
        self.server_port_entry.grid(row=1, column=1, padx=15, pady=12)
        
        # Channel 输入框
        ctk.CTkLabel(form_frame, text="频道:", font=("Microsoft YaHei", 12)).grid(
            row=2, column=0, padx=15, pady=12, sticky="w"
        )
        self.channel_var = ctk.StringVar(value=self.config.channel if self.config else "")
        self.channel_entry = ctk.CTkEntry(
            form_frame, 
            textvariable=self.channel_var,
            width=200
        )
        self.channel_entry.grid(row=2, column=1, padx=15, pady=12)
        
        # 生成并显示二维码（放在输入框和按钮之间）
        self._generate_qr_code()
        
        # 检测开机自启状态
        if not self._is_initialized:
            self.autostart_enabled = self._check_autostart()
            self._is_initialized = True
        
        # 按钮框架
        btn_frame = ctk.CTkFrame(self.app, fg_color="transparent")
        btn_frame.pack(pady=15)
        
        # 开机自启按钮
        autostart_text = "开机自启 ✓" if self.autostart_enabled else "开机自启 ✗"
        autostart_color = "#22C55E" if self.autostart_enabled else "#EF4444"
        self.autostart_btn = ctk.CTkButton(
            btn_frame, 
            text=autostart_text, 
            command=self._toggle_autostart,
            width=110,
            height=32,
            font=("Microsoft YaHei", 12),
            fg_color=autostart_color,
            hover_color="#16A34A" if self.autostart_enabled else "#DC2626"
        )
        self.autostart_btn.pack(side="left", padx=8)
        
        # 保存按钮
        save_btn = ctk.CTkButton(
            btn_frame, 
            text="保存", 
            command=self._on_save,
            width=110,
            height=32,
            font=("Microsoft YaHei", 12)
        )
        save_btn.pack(side="left", padx=8)
        
        # 关闭按钮
        close_btn = ctk.CTkButton(
            btn_frame, 
            text="关闭服务",
            command=self.close,
            width=110,
            height=32,
            font=("Microsoft YaHei", 12),
            fg_color="#71797E",
            hover_color="#5A6166"
        )
        close_btn.pack(side="left", padx=8)
        if hide:
            self.app.withdraw()
        # 运行主循环
        self.app.mainloop()
    
    def _check_autostart(self) -> bool:
        """检查是否已设置开机自启"""
        return util.check_autostart()
    
    def _toggle_autostart(self):
        """切换开机自启状态"""
        try:
            if self.autostart_enabled:
                # 删除自启
                if util.set_autostart(False):
                    self.autostart_enabled = False
                    self.autostart_btn.configure(
                        text="开机自启 ✗",
                        fg_color="#EF4444",
                        hover_color="#DC2626"
                    )
                else:
                    popup_prompt("关闭开机自启失败")
            else:
                # 添加自启
                if util.set_autostart(True):
                    self.autostart_enabled = True
                    self.autostart_btn.configure(
                        text="开机自启 ✓",
                        fg_color="#22C55E",
                        hover_color="#16A34A"
                    )
                else:
                    popup_prompt("开启开机自启失败")
        except Exception as e:
            popup_prompt(f"操作失败: {str(e)}")
    
    def _on_save(self):
        """保存配置"""
        try:
            port = int(self.server_port_var.get())
            if port < 1 or port > 65535:
                popup_prompt("端口号必须在 1-65535 之间")
                return
            
            if self.config:
                self.config.nats_url = self.nats_url_var.get()
                self.config.server_port = port
                self.config.channel = self.channel_var.get()

                if self.on_change:
                    self.on_change()
        except ValueError:
            popup_prompt("端口号必须是数字")
        except Exception as e:
            popup_prompt(f"保存失败: {str(e)}")

    def _on_hide(self):
        """隐藏窗口（不退出）"""
        self.app.withdraw()  # 隐藏窗口

    def _generate_qr_code(self):
        """生成连接信息二维码"""
        if not self.config or not self.config.token:
            return
        
        # 构建连接信息 JSON
        qr_data = {
            "address": f"http://[{util.get_ipv6()}]:{self.config.server_port}",
            "token": self.config.token
        }
        qr_string = json.dumps(qr_data, ensure_ascii=False)
        
        # 生成二维码
        qr = qrcode.QRCode(
            version=1,
            error_correction=qrcode.constants.ERROR_CORRECT_L,
            box_size=10,
            border=2,
        )
        qr.add_data(qr_string)
        qr.make(fit=True)
        
        # 创建二维码图片
        qr_img = qr.make_image(fill_color="black", back_color="white")
        
        # 转换为 CTkImage（缩小到 120x120）
        qr_pil = qr_img.convert("RGB")
        ctk_image = CTkImage(light_image=qr_pil, dark_image=qr_pil, size=(120, 120))
        
        # 显示二维码（无框架、无提示文字）
        if self.qr_label is None:
            self.qr_label = ctk.CTkLabel(self.app, image=ctk_image, text="")
            self.qr_label.pack(pady=10)
        else:
            self.qr_label.configure(image=ctk_image)

    def show_window(self):
        """显示隐藏的窗口"""
        if self.app is not None:
            self.app.deiconify()  # 显示窗口
            self.app.focus_force()  # 获取焦点

    def close(self):
        """关闭窗口并退出"""
        self.app.destroy()