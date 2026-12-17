# Private AWS sandbox

This bundle runs the Spring Boot application, Redis, MySQL and Kafka on one Linux EC2 instance. It does not create an EKS cluster or a public web endpoint. The instance needs outbound Internet access. The security group has no inbound rules. Access the app through an authenticated AWS Systems Manager session.

## Cost and lifecycle

Creating this stack incurs charges. It uses one t3.small instance with standard CPU credits, one public IPv4 address for egress, an encrypted 16 GiB gp3 root disk, and a small staging bucket in us-east-2. The initial boot schedules an OS shutdown after two hours. This is a convenience, not a budget guarantee. Stopped instances retain billable storage. Subsequent manual starts do not reschedule the shutdown. Delete the sandbox when finished. Do not use this single-node setup for real parking operations.

## Check first

Use a non-root identity in the account you own. From the extracted directory in AWS CloudShell run `python3 sandbox.py --check` for a read-only check. Only the plan type, status, credit balance, expiry and instance eligibility are displayed. If any required API call is denied or the SDK does not support the operation, stop and verify in the Billing console. Never post credentials or account IDs in chat.

The launcher checks for an active FREE plan, at least USD 1 in remaining credits, three hours before expiration and a Free Tier eligible instance. The time and credit thresholds are conservative choices for this sandbox. They are not AWS billing limits or a guarantee. A PAID account is blocked even if it has promotional credits. No plan changes are performed. Do not launch the raw template directly since it does not run these checks.

The compose.small.yaml override limits the four containers to a combined 1,508 MiB. The demo was tested locally under these limits, without simulating EC2 network, disk or CPU performance.

## Prepare the bundle

From the source root, build the JAR, then run `python deploy/sandbox.py --zip Parking-EC2.zip`. Packaging is offline. The release includes only the JAR, Dockerfile, Compose file, Docker build rules, and Linux startup script. Credentials are generated on the instance.

## Launch only after authorizing the spend

Use a trusted non-root AWS identity with CloudFormation, EC2, IAM role creation and pass-role, SSM, and S3 permissions in a sandbox account with an unmodified default VPC. Use AWS CloudShell or a machine with Python 3.10+ and a recent boto3. Never share a secret key in chat. In the extracted ZIP directory, verify your account using `aws sts get-caller-identity` and run the following only for the intended account.

```sh
python3 sandbox.py --create --account YOUR_12_DIGIT_ACCOUNT_NUMBER
```

The script only creates a new stack. It fails if the name already exists. It uploads the release into the new private bucket. The instance checks the SHA-256 digest and starts the services. The script uses SSM to check the web page, availability list and readiness endpoint. It removes the staged archive after success. If the session is interrupted, inspect the stack even if the script never reported success.

## Connect and retire

On your own workstation, use AWS CLI with the Session Manager plugin and authorized credentials. Run the printed port-forward command and visit http://127.0.0.1:28080/ while the tunnel is open. This port is distinct from the local Compose port 18080. The database stays on EC2. Closing the tunnel does not shut down the instance.

For cleanup, review CloudFormation in us-east-2 and locate the exact stack created for this test (default name parking-sandbox). Preserve any data you need first. Confirm the staging bucket is empty. If a failed launch left app.tar.gz, remove that installer from this stack's bucket. Delete the sandbox stack and verify DELETE_COMPLETE and instance termination. The database on its root volume is destroyed with the instance.
