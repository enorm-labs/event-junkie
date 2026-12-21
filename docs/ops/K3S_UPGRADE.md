# Upgrading k3s

How to move `k3s_version` without replacing the node. One command on the node, four rules, and three
checks afterwards.

**A rebuild is not required and is the expensive way to take a bump.** The OpenTofu plan does not
replace the server, because `servers.tf` ignores `user_data` (#4129). It warns that the node booted
another `user_data`. k3s upgrades in place through the same installer the node booted with. A rebuild destroys the cluster, Flux, the 14 hand-made Secrets,
`/etc/wal-g/credentials.env`, the WireGuard server key and OpenObserve's dashboards.
[CLUSTER_BOOTSTRAP.md](CLUSTER_BOOTSTRAP.md) § _Rebuilding a node_ is that procedure, for when one is
happening anyway.

## The short version

```sh
# On the node, staging first. <target> is the new pin, e.g. v1.36.5+k3s1.
sudo sh -c 'curl -sfL https://get.k3s.io | INSTALL_K3S_VERSION=<target> INSTALL_K3S_EXEC=server sh -s -'
kubectl -n kube-system wait --for=condition=complete job/helm-install-traefik --timeout=180s
kubectl -n kube-system get svc traefik -o jsonpath='{.spec.type}'   # ClusterIP, and no svclb pods
```

- Read the release notes and compare the Traefik chart **before** the upgrade.
- Bump `k3s_version` in the same change, or the next rebuild downgrades the node.
- Production only after staging passes every check.

## The sequence

```sh
# 1. Read the release notes, for EVERY version between the pin and the target.
#    https://github.com/k3s-io/k3s/releases — see "Reading the release notes" below.
gh release view 'v1.36.4+k3s1' --repo k3s-io/k3s

# 2. Compare the packaged Traefik chart across the two versions. See "Traefik" below.
for v in v1.36.3+k3s1 v1.36.4+k3s1; do
  curl -fsSL "https://raw.githubusercontent.com/k3s-io/k3s/${v//+/%2B}/manifests/traefik.yaml" \
    | grep -oE 'traefik-[0-9.]+\+up[0-9.]+\.tgz'
done

# 3. Bump `k3s_version` in infra/modules/environment/variables.tf, in the same change.

# 4. On the node, as root. Staging first, production only after staging has held.
#    `sudo sh -c` because the pipe runs as the caller otherwise, and the installer needs root.
ssh -i ~/.ssh/id_ed25519_hetzner -o IdentitiesOnly=yes ops@10.10.1.1 \
  "sudo sh -c 'curl -sfL https://get.k3s.io | INSTALL_K3S_VERSION=v1.36.5+k3s1 INSTALL_K3S_EXEC=server sh -s -'"

# 5. Verify, in this order. `10.10.1.1` is staging, `10.10.0.1` production — CLUSTER_ACCESS.md.
ssh -i ~/.ssh/id_ed25519_hetzner -o IdentitiesOnly=yes ops@10.10.1.1 'k3s --version'
kubectl get nodes -o wide                                          # Ready, and the new version
kubectl -n kube-system get svc traefik -o jsonpath='{.spec.type}'  # still ClusterIP
kubectl -n kube-system get pods | grep svclb                       # must return nothing
kubectl get pods -A                                                # everything back, none restarting
flux get all -A                                                    # everything Ready
kubectl -n kube-system get jobs,pods | grep helm-install           # each job Complete, no new pods a minute later
scripts/o2-query.sh <env> sql "SELECT max(_timestamp) FROM k8s_events" --hours 1     # newer than the restart
```

**The last line checks the Kubernetes events.** The API-server restart can stop the collector's `k8sobjects` watches. If no record is newer than the
restart, delete the gateway collector pod. [CLUSTER_BOOTSTRAP.md](CLUSTER_BOOTSTRAP.md#after-a-reboot-check-the-kubernetes-events) has the command
([#3198](https://github.com/enorm-labs/event-junkie/issues/3198)).

**Check every packaged chart, not only Traefik.** k3s installs each one through a `helm-install-*` job.
A failed job retries every few seconds. Each attempt writes a Helm release Secret into the datastore.
v1.37.3 did this with `gateway-api-crd` on both nodes ([#6157](https://github.com/enorm-labs/event-junkie/issues/6157)).
If a job is still new a minute later, read `helm -n kube-system history <chart>`.

**The last check differs by environment, because staging has no public address.** Traefik binds the
node's ports itself, so ask the node. **Send the Host header it routes on** — a bare `https://localhost/`
returns 404 from a perfectly healthy Traefik, because no router matches that name:

```sh
# staging — the Let's Encrypt staging CA is why -k is correct
ssh -i ~/.ssh/id_ed25519_hetzner -o IdentitiesOnly=yes ops@10.10.1.1 \
  'curl -sS -o /dev/null -w "%{http_code}\n" -k --resolve staging.event-junkie.de:443:127.0.0.1 https://staging.event-junkie.de/'

# production — from anywhere
curl -sS -o /dev/null -w '%{http_code}\n' https://<the host>/
```

## The four rules

- **The environment and the arguments must match what the node already runs.** The install script
  rewrites the systemd unit from what it is given. Upstream writes it as
  `<EXISTING_K3S_ENV> sh -s - <EXISTING_K3S_ARGS>`. Here that is `INSTALL_K3S_EXEC=server` and no
  positional arguments, which is what `cloud-init/k3s.sh` passes. Everything else the server reads
  lives in `/etc/rancher/k3s/config.yaml`, and the script does not touch it.
- **Run the installer, not `k3s.sh`.** That script rewrites `/etc/rancher/k3s/config.yaml` from
  `bootstrap.env`, which a live node does not have to hand.
- **Take a baseline first.** `kubectl get pods -A` and `flux get all -A` before the upgrade are what
  make the checks afterwards a comparison rather than an impression.
- **`-i` and `IdentitiesOnly=yes` are not optional**, unless `~/.ssh/config` carries the block in
  [CLUSTER_ACCESS.md](CLUSTER_ACCESS.md). Without them ssh offers the wrong key and the node answers
  `Permission denied (publickey)`, which reads as a broken account.
- **Never `INSTALL_K3S_CHANNEL`.** The pin exists so a destroy and apply cycle cannot produce a
  different cluster. A channel defeats that from the other direction.
- **Bump the pin in the same change.** A node upgraded without it is a node the next rebuild silently
  downgrades.

## What it costs

**The script restarts k3s itself**, so no `systemctl restart` follows it. containerd is replaced with
the binary. Every workload on the node restarts, and the API is briefly away. On a single-node
cluster that is a short outage of everything, which is why staging goes first.

**A downgrade is not promised.** The datastore schema can move forward between minors. Within a patch
line it is usually fine. The recovery for a bad upgrade is the rebuild this document exists to avoid.

## Reading the release notes

**Read every version between the pin and the target, not only the target.** k3s ships a patch roughly
monthly. Two behind means two sets of notes, and a breaking change in the middle one still applies.

Look for the `> [!WARNING]` and `> [!IMPORTANT]` blocks at the top, the **Embedded Component
Versions** table, and anything naming Traefik, containerd, etcd or the datastore. The component table
is the useful part: it says what actually moved.

**A warning at the top may describe a change from an earlier release in the same line.** k3s repeats
them. The v1.36.4 notes carry a Traefik chart warning that **v1.36.2** introduced. The packaged chart
is identical either side of v1.36.4, so it says nothing about that bump. Check which release
introduced a warning before you treat it as this one's:

```sh
for v in v1.36.2+k3s1 v1.36.3+k3s1 v1.36.4+k3s1; do
  printf '%s ' "$v"
  gh release view "$v" --repo k3s-io/k3s --json body --jq '.body' | grep -c 'Traefik chart to v40'
done
```

**A warning that does apply is a reason to stop, not a reason to hurry.** The upgrade is cheap and
reversing it is not.

## Traefik

**k3s packages the Traefik chart, so a k3s upgrade can move it.** Upstream did exactly that between
v1.31 and v1.32, where Traefik went from v2 to v3.

`deploy/clusters/*/traefik-host-ports.yaml` sets `service.spec.type: ClusterIP`, which frees ports 80
and 443 for Traefik's own `hostPort`. A chart release that stops reading that key brings svclb back,
svclb takes the ports, and the site stops answering. **So compare the chart before upgrading, not
after** — step 2 above. The part after `+up` is the upstream chart version, and k3s owns the part
before it. The same upstream version either side means the values keys did not change.

**The Traefik image can move a minor while the chart stands still.** v1.37.4 took Traefik from 3.7.19 to 3.8.1 on the same chart.
So compare the `tag:` in the same manifest too. When its minor moves, read the
[Traefik migration guide](https://doc.traefik.io/traefik/migrate/v3/) for every version between the two.

**Render the new chart when its `+up` major changes.** A major can rename values keys. A k3s patch can also move the major.
v1.37.3 moved it from 41 to 42. Render the upstream chart with the values k3s packages
and with `traefik-host-ports.yaml`. Then check that the Service is `ClusterIP`, the strategy is `Recreate`, and the container ports carry `hostPort` 80 and 443. The chart refuses an image newer than it supports. So render the target chart, not the old one.

```sh
T=v1.37.4+k3s1; C=42.4.1                                   # C: the part after +up
curl -fsSL "https://raw.githubusercontent.com/k3s-io/k3s/${T//+/%2B}/manifests/traefik.yaml" \
  | sed -n '/valuesContent: |-/,$p' | tail -n +2 | sed 's/^    //' > /tmp/k3s-values.yaml
sed -n '/valuesContent: |-/,$p' deploy/clusters/production/traefik-host-ports.yaml | tail -n +2 | sed 's/^    //' > /tmp/ours.yaml
helm repo add traefik https://traefik.github.io/charts && helm repo update traefik
helm template traefik traefik/traefik --version "$C" -n kube-system -f /tmp/k3s-values.yaml -f /tmp/ours.yaml \
  | grep -nE '  type: (ClusterIP|LoadBalancer|Recreate|RollingUpdate)|hostPort:'
```

**A `helm-install-traefik` pod in `Error` right after the restart is expected.** On both nodes in
#2733 the first attempt failed seconds after the restart, probably before the API was ready. The job
retried without help and upgraded the chart, and a new Traefik pod followed. Wait for that pod
before the Traefik checks, or they read the old one:

```sh
kubectl -n kube-system wait --for=condition=complete job/helm-install-traefik --timeout=180s
kubectl -n kube-system rollout status deploy/traefik --timeout=180s
```

An `Error` that is still there after these commands time out is a real failure. Read the job's log.

## Crossing a minor

**A new minor changes the Kubernetes API server, so it needs two more checks before step 4.**

**1. Read the Kubernetes upgrade notes.** The k3s notes link `CHANGELOG-1.NN.md`. Read its _Urgent Upgrade Notes_ section, and check each
`ACTION REQUIRED` item against the nodes. The nodes run Ubuntu without SELinux, the datastore is SQLite through kine, and no workload uses an alpha API.

```sh
curl -fsSL https://raw.githubusercontent.com/kubernetes/kubernetes/master/CHANGELOG/CHANGELOG-1.37.md \
  | awk '/## Urgent Upgrade Notes/{f=1} f&&/^## Changes by Kind/{exit} f'
```

**2. Copy the datastore, then upgrade.** A downgrade across a minor is not likely to work. So copy the SQLite datastore before the installer runs.
PostgreSQL is outside k3s, so this copy keeps the cluster objects only.

The nodes have no `sqlite3`, and a copy of a live `state.db` and its WAL can be inconsistent. So stop k3s first, copy the directory, and run the
installer, which starts k3s again. The containers continue to run while k3s is stopped. This command replaces the installer call in step 4:

```sh
ssh -i ~/.ssh/id_ed25519_hetzner -o IdentitiesOnly=yes ops@10.10.1.1 \
  "sudo systemctl stop k3s && sudo cp -a /var/lib/rancher/k3s/server/db /root/k3s-db-<pin> && sudo sh -c 'curl -sfL https://get.k3s.io | INSTALL_K3S_VERSION=<target> INSTALL_K3S_EXEC=server sh -s -'"
```

`<pin>` is the version the node runs now. The directory is about 60 MB. Delete it when the new version runs without a fault for a day.

## Why not `system-upgrade-controller`

It is k3s's other documented method, and it installs a controller, a CRD and a plan to drain and
upgrade nodes in order. There is one node per cluster and no agents, so it automates a single
command. Reconsider it when there is more than one node.

For the same reason the chart has no PodDisruptionBudget. A PDB limits evictions only, and nothing
here evicts: the upgrade is in place, and a rolling update follows the Deployment's own strategy. On
one node a PDB also blocks `kubectl drain`, because an evicted pod has no other node to go to. Add
one for the BFF and the frontend together with the second node.

## Links

- [k3s releases](https://github.com/k3s-io/k3s/releases) — the notes, one per version, with the
  component table at the bottom of each
- [k3s manual upgrades](https://docs.k3s.io/upgrades/manual) — the commands above come from here
- [k3s automated upgrades](https://docs.k3s.io/upgrades/automated) — `system-upgrade-controller`
- [CLUSTER_BOOTSTRAP.md](CLUSTER_BOOTSTRAP.md) § _Rebuilding a node_ — when a rebuild is the point
- [PLATFORM_SETUP.md](PLATFORM_SETUP.md) §8.2 — what else is and is not patched automatically
- [ADR-024](../adr/ADR-024_DEPENDENCY_UPDATE_BOUNDARY.md) — why a bot watches this pin and never
  proposes it
