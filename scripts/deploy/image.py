"""Build/pull and publish immutable ECR revisions safely on workflow retries."""
import argparse
import subprocess
import boto3
from botocore.exceptions import ClientError


def exists(ecr, repository, tag):
    try:
        ecr.describe_images(repositoryName=repository, imageIds=[{'imageTag': tag}])
        return True
    except ClientError as error:
        if error.response['Error']['Code'] == 'ImageNotFoundException':
            return False
        raise


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('operation', choices=['prepare', 'publish'])
    parser.add_argument('--image', required=True)
    parser.add_argument('--context', default='.')
    parser.add_argument('--dockerfile', default='Dockerfile')
    parser.add_argument('--service')
    parser.add_argument('--platform')
    args = parser.parse_args()
    repository, tag = args.image.split('/', 1)[1].rsplit(':', 1)
    present = exists(boto3.Session(region_name='ap-southeast-1').client('ecr'), repository, tag)
    if args.operation == 'publish':
        if present:
            print('Immutable image already published; retaining the existing revision.')
        else:
            subprocess.run(['docker', 'push', args.image], check=True)
    elif present:
        # Scan the actual published immutable artifact on reruns.
        subprocess.run(['docker', 'pull'] + (['--platform', args.platform] if args.platform else []) + [args.image], check=True)
    else:
        command = ['docker', 'buildx', 'build', '--load', '--provenance=false', '--platform', args.platform] if args.platform else ['docker', 'build']
        command += ['-f', args.dockerfile, '-t', args.image]
        if args.service:
            command += ['--build-arg', f'SERVICE={args.service}']
        subprocess.run(command + [args.context], check=True)


if __name__ == '__main__':
    main()
