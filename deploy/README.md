# Deployment notes

These optional examples assume a trusted development environment. The local build needs no cloud account. Provisioning infrastructure and calling AWS services can incur charges.

## Jenkins

Use a multibranch pipeline with a dedicated Linux agent labeled `linux-docker`, a local Docker daemon with Compose, JDK 17 or 21, Maven 3.9, Python 3.9+, and the Jenkins JUnit plugin. Configure your repository webhook to build the target branch on merge. Use a trusted agent with port 18080 free. The pipeline runs Java tests against H2 and MySQL, runs the Lambda tests, builds the container, checks the isolated Compose stack and archives the JAR. Its cleanup removes only the per-build Compose project and its volumes. It does not publish artifacts to an external registry or deploy infrastructure.

## Kubernetes and Amazon EKS

Use an existing test cluster with an EC2 node group, an isolated namespace, permission to pull a private image, and private connectivity to MySQL, Kafka and Redis. The manifest contains a Deployment and internal Service. It does not create a cluster or databases.

1. Package the JAR, build the Docker image and publish it to an authorized registry with a unique version tag. Replace `example.invalid/parking:replace-me` in a copy of `k8s.yaml` with the immutable image reference.
2. Use a dedicated empty test database. The stream profile initializes schema and sample data on startup. Ensure the database principal can initialize those tables. Configure a dedicated broker and Redis instance. The demo creates topics with four partitions and replication factor one.
3. Supply a namespaced Secret named `parking-config` through your normal secret management process. Provide `DB_URL` (a JDBC URL), `DB_USER`, `DB_PASSWORD`, `SENSOR_KEY`, `KAFKA_SERVERS`, and `REDIS_HOST`. For managed services, supply matching TLS and authentication properties through Spring Boot configuration. Never add real credentials to source control.
4. Verify the cluster context and target namespace. Apply the edited copy in a test namespace, monitor the rollout, and use a local port forward for inspection.

```sh
kubectl config current-context
kubectl -n parking-demo apply -f /path/to/rendered.yaml
kubectl -n parking-demo rollout status deployment/parking
kubectl -n parking-demo port-forward service/parking 18080:80
```

The rollout requests two replicas with zero unavailable pods and one surge pod. Probes check application health. They do not prove availability during release. Confirm by running continuous client requests through the service while replacing an image. Test credential rotation, consumer recovery, schema changes and failure handling before any real deployment.

## Optional AWS reporting path

The SAM template in `aws/template.yaml` defines a REST API, per-key throttling via a usage plan, IAM authorization, a Python Lambda function and a private encrypted S3 bucket. The function accepts only four aggregate numeric fields and writes one JSON object per accepted POST. Repeated uploads create separate objects.

- Validate with `cfn-lint aws/template.yaml`. With a separately approved AWS sandbox, run SAM build and guided deployment from the aws directory. Review resources, permissions, region and cost before deploying.
- Grant a trusted exporter permission to invoke the POST route. Set the environment variables `AWS_REGION`, `SUMMARY_URL` (the stack output), and `SUMMARY_API_KEY` (the usage-plan key). The key meters requests. IAM signatures authorize them.
- Run `python aws/send_summary.py --lot 1` from the root with botocore installed, AWS credentials configured and the local Compose stack running. Inspect the resulting object under `summaries/YYYY/MM/DD/1/`. The exported numbers are client-provided and require a trusted caller.
- No AWS credential or API key is embedded in the browser. Garage search and reservations use Spring Boot directly. Only the optional exporter calls API Gateway.
- When retiring a sandbox, account for any archived S3 objects before removing the stack.
