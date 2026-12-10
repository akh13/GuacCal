#!/usr/bin/env python3
"""
Fills the throwaway Guacamole started by dev/run.sh with test data: two
ordinary users and three connections they can both see. Run it once after
"dev/run.sh up". All three connections open a shell on the test SSH
server that dev/run.sh starts.

Test logins (throwaway instance only): alice / alice-pw, bob / bob-pw,
and Guacamole's stock administrator guacadmin / guacadmin.
"""

import json
import os
import urllib.error
import urllib.parse
import urllib.request

BASE = "http://localhost:%s/guacamole" % os.environ.get("GUACCAL_DEV_PORT", "8089")
DATA = "/api/session/data/postgresql"


def request(method, path, token=None, body=None, form=None):
    url = BASE + path + ("?token=" + token if token else "")
    data, headers = None, {}
    if body is not None:
        data, headers = json.dumps(body).encode(), {"Content-Type": "application/json"}
    if form is not None:
        data = urllib.parse.urlencode(form).encode()
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req) as response:
            return response.status, response.read().decode()
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode()


def main():
    status, body = request("POST", "/api/tokens",
                           form={"username": "guacadmin", "password": "guacadmin"})
    admin = json.loads(body)["authToken"]

    for user in ("alice", "bob"):
        status, _ = request("POST", DATA + "/users", admin,
                            {"username": user, "password": user + "-pw", "attributes": {}})
        print("user", user, status)

    identifiers = []
    for name in ("node-one", "node-two", "node-three"):
        status, body = request("POST", DATA + "/connections", admin, {
            "name": name, "parentIdentifier": "ROOT", "protocol": "ssh",
            "parameters": {"hostname": "guaccal-dev-target", "port": "2222",
                           "username": "tester", "password": "tester-pw"},
            "attributes": {}})
        if status == 200:
            identifiers.append(json.loads(body)["identifier"])
        print("connection", name, status)

    for user in ("alice", "bob"):
        patch = [{"op": "add", "path": "/connectionPermissions/" + i, "value": "READ"}
                 for i in identifiers]
        status, _ = request("PATCH", DATA + "/users/" + user + "/permissions", admin, patch)
        print("grant", user, status)


if __name__ == "__main__":
    main()
