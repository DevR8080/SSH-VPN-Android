# SSH Proxy VPN

The app opens directly into the VPN UI.

## Server profiles JSON

Set the profile URL in **Settings → Profiles JSON**. The app accepts either a top-level JSON array or an object containing a `servers`, `profiles`, or `data` array.

Example:

```json
[
  {
    "id": "de-frankfurt-1",
    "name": "Frankfurt 1",
    "location": "Germany",
    "address": "ssh1.example.com",
    "port": 22,
    "dns": "1.1.1.1",
    "mtu": 1500
  }
]
```

The loader also accepts `host` instead of `address`, and `sshPort` instead of `port`.

## SSH credentials

The SSH **username** and **password** are entered directly on the Home screen. They are stored with the normal VPN config on the device and are applied to the selected server profile.

## Default profile URL

The code currently uses:

`https://example.com/ssh-servers.json`

Change `ServerProfilesApi.DEFAULT_URL` if you want to ship a fixed default, or set the real URL in the app Settings screen.
