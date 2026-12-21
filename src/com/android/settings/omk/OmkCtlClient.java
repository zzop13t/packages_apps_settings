/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.settings.omk;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Client for the omk-ctl unix-socket bridge.
 *
 * Settings runs as system_app (uid 1000) and cannot invoke the OMK CLI tools
 * directly (they require the keystore uid and access to
 * /data/misc/keystore/omk). omk-ctl runs as the keystore user and forwards a
 * fixed whitelist of commands.
 */
public final class OmkCtlClient {
    public static final String SOCKET_NAME = "omk_ctl";  // abstract namespace

    private OmkCtlClient() {}

    public static final class Response {
        public final boolean ok;
        public final String payload;

        Response(boolean ok, String payload) {
            this.ok = ok;
            this.payload = payload;
        }
    }

    public static Response call(String cmd, String arg) throws IOException {
        try (LocalSocket socket = new LocalSocket()) {
            socket.connect(new LocalSocketAddress(SOCKET_NAME,
                    LocalSocketAddress.Namespace.ABSTRACT));
            socket.setSoTimeout(20000);
            OutputStream out = socket.getOutputStream();
            String req = (arg == null || arg.isEmpty()) ? cmd : cmd + "\t" + arg;
            out.write(req.getBytes(StandardCharsets.UTF_8));
            out.write('\n');
            out.flush();

            InputStream in = socket.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] tmp = new byte[4096];
            int n;
            while ((n = in.read(tmp)) != -1) {
                buf.write(tmp, 0, n);
            }
            String resp = new String(buf.toByteArray(), StandardCharsets.UTF_8);
            int nl = resp.indexOf('\n');
            String head = nl >= 0 ? resp.substring(0, nl) : resp;
            String body = nl >= 0 ? resp.substring(nl + 1) : "";
            if ("OK".equals(head)) {
                return new Response(true, body);
            }
            if ("ERR".equals(head)) {
                return new Response(false, body.isEmpty() ? resp : body);
            }
            throw new IOException("unexpected response: " + resp);
        }
    }
}
