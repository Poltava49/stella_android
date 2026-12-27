"""Atomic publication that cannot replace even an empty destination directory."""

from __future__ import annotations

import ctypes
import errno
import os
import sys
from pathlib import Path

from .common import Failure, require


def publish_noreplace(stage: Path, output: Path) -> None:
    library = ctypes.CDLL(None, use_errno=True)
    symbol = "renamex_np" if sys.platform == "darwin" else "renameat2"
    require(
        sys.platform in ("darwin", "linux"), "E_ENV", "Unsupported publication host"
    )
    function = getattr(library, symbol, None)
    if function is None:
        raise Failure("E_ENV", "No-replace publication unavailable")
    function.restype = ctypes.c_int
    if sys.platform == "darwin":
        function.argtypes = [ctypes.c_char_p, ctypes.c_char_p, ctypes.c_uint]
        result = function(os.fsencode(stage), os.fsencode(output), 4)
    else:
        function.argtypes = [
            ctypes.c_int,
            ctypes.c_char_p,
            ctypes.c_int,
            ctypes.c_char_p,
            ctypes.c_uint,
        ]
        result = function(-100, os.fsencode(stage), -100, os.fsencode(output), 1)
    if result:
        code = (
            "E_INTEGRITY"
            if ctypes.get_errno() in (errno.EEXIST, errno.ENOTEMPTY)
            else "E_ENV"
        )
        raise Failure(code, "No-replace publication refused")
