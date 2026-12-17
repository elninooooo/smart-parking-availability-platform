"""Assemble a restricted release locally. Create a new AWS sandbox only on explicit request."""
import argparse
from datetime import datetime, timedelta, timezone
from decimal import Decimal
import hashlib
import io
from pathlib import Path
import tarfile
import time
from zipfile import ZipFile, ZIP_STORED

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent


def package():
    bundle = HERE / "app.tar.gz"
    if not (ROOT / "target/parking.jar").is_file():
        if not bundle.exists():
            raise SystemExit("Build target/parking.jar before packaging")
        return bundle
    with tarfile.open(bundle, "w:gz", compresslevel=1) as archive:
        for path in ["compose.yaml", "Dockerfile", ".dockerignore", "target/parking.jar", "deploy/launch.sh", "deploy/compose.small.yaml"]:
            content = (ROOT / path).read_bytes()
            if not path.endswith(".jar"):
                content = content.replace(b"\r\n", b"\n")
            info = tarfile.TarInfo(path.split("deploy/", 1)[-1])
            info.size = len(content)
            archive.addfile(info, io.BytesIO(content))
    return bundle


def verify_plan(plan, now):
    credit = plan.get("accountPlanRemainingCredits") or {}
    amount = Decimal(str(credit.get("amount") or 0))
    expires = plan.get("accountPlanExpirationDate")
    kind = plan.get("accountPlanType")
    state = plan.get("accountPlanStatus")
    print("Plan:", kind, state, "| remaining credits:", amount, credit.get("unit"), "| ends:", expires)
    if kind != "FREE" or state != "ACTIVE":
        raise SystemExit("Requires an active Free account plan. No resources created.")
    if not expires or expires < now + timedelta(hours=3):
        raise SystemExit("Expiration date missing or insufficient time. No resources created.")
    if not amount.is_finite() or amount < 1 or credit.get("unit") != "USD":
        raise SystemExit("This demo requires a USD 1 credit cushion. No resources created.")


def main():
    flags = argparse.ArgumentParser()
    flags.add_argument("--zip", type=Path, help="Package only, no AWS connection")
    flags.add_argument("--check", action="store_true", help="Read-only Free Tier and instance check")
    flags.add_argument("--create", action="store_true", help="Create billable resources")
    flags.add_argument("--account", help="Expected AWS account number")
    flags.add_argument("--region", default="us-east-2")
    flags.add_argument("--name", default="parking-sandbox")
    options = flags.parse_args()
    if options.zip:
        if options.create or options.check:
            raise SystemExit("Choose package or create")
        with ZipFile(options.zip, "w", ZIP_STORED) as archive:
            for f in (package(), HERE / "ec2.yaml", HERE / "sandbox.py", HERE / "EC2.md"):
                archive.write(f, f.name)
        print("Local bundle ready. No AWS requests made.")
        return
    if options.check and options.create:
        raise SystemExit("Use --check by itself")
    if not options.check and (not options.create or not options.account):
        flags.print_help()
        return
    if options.region != "us-east-2":
        raise SystemExit("This demo is scoped to us-east-2")
    import boto3
    session = boto3.Session(region_name=options.region)
    identity = session.client("sts").get_caller_identity()
    if not options.check and (identity["Account"] != options.account or identity["Arn"].endswith(":root")):
        raise SystemExit("Use a non-root role in the intended AWS account.")
    verify_plan(session.client("freetier", region_name="us-east-1").get_account_plan_state(), datetime.now(timezone.utc))
    network = session.client("ec2")
    types = network.describe_instance_types(InstanceTypes=["t3.small"])["InstanceTypes"]
    if not types or not types[0].get("FreeTierEligible"):
        raise SystemExit("t3.small eligibility not verified. No resources created.")
    if options.check:
        print("t3.small marked Free Tier eligible. No resources created.")
        return
    available = network.describe_subnets(Filters=[
        {"Name":"default-for-az", "Values":["true"]},
        {"Name":"state", "Values":["available"]}])["Subnets"]
    subnets = [s for s in available if s["AvailableIpAddressCount"] and s["MapPublicIpOnLaunch"]]
    if not subnets:
        raise SystemExit("No default public subnet found. No resources created.")
    subnet = subnets[0]
    payload = package().read_bytes()
    values = {"Vpc": subnet["VpcId"], "Subnet": subnet["SubnetId"],
              "ReleaseSHA": hashlib.sha256(payload).hexdigest()}
    cf = session.client("cloudformation")
    stack = cf.create_stack(StackName=options.name, TemplateBody=(HERE/"ec2.yaml").read_text(),
        Parameters=[{"ParameterKey": k, "ParameterValue": v} for k,v in values.items()],
        Capabilities=["CAPABILITY_IAM"], OnFailure="DELETE",
        Tags=[{"Key": "Application", "Value": "SmartParkingDemo"}])["StackId"]
    print("Creating", options.name, "in", options.region, flush=True)
    print("This stack and its disk require cleanup even if the instance stops. See EC2.md.", flush=True)
    cf.get_waiter("stack_create_complete").wait(StackName=stack, WaiterConfig={"Delay":10,"MaxAttempts":90})
    result = cf.describe_stacks(StackName=stack)["Stacks"][0]
    outputs = {x["OutputKey"]:x["OutputValue"] for x in result["Outputs"]}
    bucket, host = outputs["StagingBucket"], outputs["HostId"]
    print("Instance", host, "staging bucket", bucket, flush=True)
    storage = session.client("s3")
    storage.put_object(Bucket=bucket, Key="app.tar.gz", Body=payload, ServerSideEncryption="AES256")
    ssm = session.client("ssm")
    for _ in range(60):
        active = ssm.describe_instance_information(Filters=[{"Key":"InstanceIds","Values":[host]}])
        if any(i["PingStatus"] == "Online" for i in active["InstanceInformationList"]):
            break
        time.sleep(10)
    else:
        raise SystemExit("SSM not ready. Check the sandbox stack and billing.")
    cmd = ssm.send_command(InstanceIds=[host], DocumentName="AWS-RunShellScript",
        Parameters={"commands":[
            "timeout 900 cloud-init status --wait || exit 1",
            "curl -fsS http://127.0.0.1:18080/api/lots | grep -q 'Harbor Exchange' || exit 1",
            "curl -fsS http://127.0.0.1:18080/actuator/health/readiness | grep -q 'UP' || exit 1",
            "curl -fsS http://127.0.0.1:18080/ | grep -q 'Parkline' || exit 1"]})["Command"]["CommandId"]
    for _ in range(110):
        time.sleep(10)
        try:
            status=ssm.get_command_invocation(CommandId=cmd,InstanceId=host)["Status"]
        except ssm.exceptions.InvocationDoesNotExist:
            continue
        if status == "Success":
            storage.delete_object(Bucket=bucket, Key="app.tar.gz")
            print("Verified the EC2 API, readiness and web page. Start your local SSM tunnel with")
            print("aws ssm start-session --region us-east-2 --target",host,
                  "--document-name AWS-StartPortForwardingSession",
                  "--parameters portNumber=18080,localPortNumber=28080")
            print("Then visit http://127.0.0.1:28080/")
            return
        if status not in ("Pending","InProgress","Delayed"):
            raise SystemExit("Remote verification failed. Check cloud-init and SSM, then clean up.")
    raise SystemExit("Verification timed out. Review the stack and cleanup instructions.")


if __name__ == "__main__":
    main()
