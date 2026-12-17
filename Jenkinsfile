pipeline {
    agent { label 'linux-docker' }
    options {
        disableConcurrentBuilds()
        timeout(time: 20, unit: 'MINUTES')
    }
    environment {
        PARKING_TEST_MYSQL = 'true'
    }
    stages {
        stage('Verify') {
            steps {
                sh 'mvn -B -ntp clean verify'
                sh 'python3 -m unittest discover -s aws'
            }
            post {
                always { junit 'target/surefire-reports/*.xml' }
            }
        }
        stage('Container integration') {
            steps {
                sh '''
                    set -eu
                    project="parking-ci-$(printf '%s' "$BUILD_TAG" | sha256sum | cut -c1-16)"
                    export PARKING_IMAGE="smart-parking:$project"
                    export PARKING_PORT=18080
                    trap 'docker compose -p "$project" down --volumes' EXIT
                    docker compose -p "$project" up -d --build
                    python3 tools/check.py
                '''
            }
        }
        stage('Archive') {
            steps { archiveArtifacts artifacts: 'target/parking.jar', fingerprint: true }
        }
    }
}
