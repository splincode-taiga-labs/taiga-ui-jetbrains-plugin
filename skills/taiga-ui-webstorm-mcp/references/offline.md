## Offline and permissions

Offline only uses installed packages, cached CDN icon metadata and cached or bundled documentation. A documentation major is not proof of minor-version compatibility. Missing sources, unconfirmed exports and partial findings must be reported explicitly.

For CDN-only projects, inspect `sources.cdnIconCache` in Project Doctor when icon lookup is unavailable. The user can populate the cache via Refresh catalog in the icon browser under Cache first or Online. Never switch the network mode automatically. For an offline acceptance run, check `networkPolicy` and compare `networkRequests` before and after read-only calls. Missing counters or changed counts do not establish a successful offline run.

The plugin's network policy does not control the AI model or Angular/Nx package installation. Do not bypass IDE permissions, corporate network restrictions, or user confirmation. Do not send workspace content to external documentation services.
